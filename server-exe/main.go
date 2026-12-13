package main

import (
	"crypto/rand"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"log"
	"math"
	"net"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"

	"tailscale.com/tsnet"
)

// ---------- Config ----------
type Config struct {
	Hostname        string `json:"hostname"`
	Port            int    `json:"port"`
	Role            string `json:"role"` // primary | standby
	APIKey          string `json:"api_key"`
	TsnetAuthKey    string `json:"tsnet_auth_key"`
	TsnetEnabled    bool   `json:"tsnet_enabled"`
	CloudflareToken string `json:"cloudflare_token"`
	SwitchStrategy  string `json:"switch_strategy"` // auto|tsnet|cloudflare
	LatencyThreshMs int    `json:"latency_threshold_ms"`
	DataFile        string `json:"data_file"`
}

func defaultConfig() Config {
	return Config{Hostname: "order-server-pc", Port: 8080, Role: "primary",
		APIKey: "change-me", TsnetEnabled: true, SwitchStrategy: "auto",
		LatencyThreshMs: 600, DataFile: "data.json"}
}

func loadConfig(path string) Config {
	cfg := defaultConfig()
	b, err := os.ReadFile(path)
	if err != nil {
		return cfg
	}
	for _, line := range strings.Split(string(b), "\n") {
		line = strings.TrimSpace(line)
		if line == "" || strings.HasPrefix(line, "#") {
			continue
		}
		k, v, ok := strings.Cut(line, ":")
		if !ok {
			continue
		}
		k, v = strings.TrimSpace(k), strings.Trim(strings.TrimSpace(v), `"'`)
		switch k {
		case "hostname":
			cfg.Hostname = v
		case "port":
			cfg.Port, _ = strconv.Atoi(v)
		case "role":
			cfg.Role = v
		case "api_key":
			cfg.APIKey = v
		case "tsnet_auth_key":
			cfg.TsnetAuthKey = v
		case "tsnet_enabled":
			cfg.TsnetEnabled = v == "true"
		case "cloudflare_token":
			cfg.CloudflareToken = v
		case "switch_strategy":
			cfg.SwitchStrategy = v
		case "latency_threshold_ms":
			cfg.LatencyThreshMs, _ = strconv.Atoi(v)
		case "data_file":
			cfg.DataFile = v
		}
	}
	if cfg.Port <= 0 || cfg.Port > 65535 {
		cfg.Port = 8080
	}
	if cfg.Role != "standby" {
		cfg.Role = "primary"
	}
	if cfg.LatencyThreshMs <= 0 {
		cfg.LatencyThreshMs = 600
	}
	return cfg
}

func saveConfig(path string, c Config) error {
	s := fmt.Sprintf(`# order-server config
hostname: %s
port: %d
role: %s
api_key: %s
tsnet_enabled: %v
tsnet_auth_key: %s
cloudflare_token: %s
switch_strategy: %s
latency_threshold_ms: %d
data_file: %s
`, c.Hostname, c.Port, c.Role, c.APIKey, c.TsnetEnabled, c.TsnetAuthKey,
		c.CloudflareToken, c.SwitchStrategy, c.LatencyThreshMs, c.DataFile)
	return os.WriteFile(path, []byte(s), 0600)
}

// ---------- Data ----------
type Order struct {
	ID           string  `json:"id"`
	Merchant     string  `json:"merchant"`
	MerchantAddr string  `json:"merchant_addr"`
	CustomerAddr string  `json:"customer_addr"`
	MLat         float64 `json:"merchant_lat"`
	MLng         float64 `json:"merchant_lng"`
	CLat         float64 `json:"customer_lat"`
	CLng         float64 `json:"customer_lng"`
	FeeCents     int64   `json:"fee_cents"`
	Status       string  `json:"status"` // pending|grabbed|picked|delivered|exception|cancelled
	RiderID      string  `json:"rider_id,omitempty"`
	Version      int64   `json:"version"`
	CreatedAt    int64   `json:"created_at"`
	UpdatedAt    int64   `json:"updated_at"`
	Note         string  `json:"note,omitempty"`
}
type Rider struct {
	ID        string `json:"id"`
	Phone     string `json:"phone"`
	Name      string `json:"name"`
	PassHash  string `json:"pass_hash"`
	Status    string `json:"status"` // pending|approved|disabled
	Online    bool   `json:"online"`
	CreatedAt int64  `json:"created_at"`
}
type Location struct {
	RiderID string  `json:"rider_id"`
	Lat     float64 `json:"lat"`
	Lng     float64 `json:"lng"`
	Speed   float64 `json:"speed_kmh"`
	At      int64   `json:"at"`
}
type Change struct {
	Seq  int64           `json:"seq"`
	Kind string          `json:"kind"`
	Data json.RawMessage `json:"data"`
	At   int64           `json:"at"`
}
type Store struct {
	mu        sync.Mutex
	Orders    map[string]*Order    `json:"orders"`
	Riders    map[string]*Rider    `json:"riders"` // by phone
	Tokens    map[string]string    `json:"tokens"` // token -> phone
	Locations map[string]*Location `json:"locations"`
	Changes   []Change             `json:"changes"`
	Seq       int64                `json:"seq"`
	OrderSeq  int64                `json:"order_seq"`
	file      string
}

func newStore(file string) *Store {
	s := &Store{Orders: map[string]*Order{}, Riders: map[string]*Rider{},
		Tokens: map[string]string{}, Locations: map[string]*Location{}, file: file}
	if b, err := os.ReadFile(file); err == nil {
		_ = json.Unmarshal(b, s)
		if s.Orders == nil {
			s.Orders = map[string]*Order{}
		}
		if s.Riders == nil {
			s.Riders = map[string]*Rider{}
		}
		if s.Tokens == nil {
			s.Tokens = map[string]string{}
		}
		if s.Locations == nil {
			s.Locations = map[string]*Location{}
		}
	}
	return s
}
func (s *Store) persist() {
	b, _ := json.MarshalIndent(s, "", " ")
	tmp := s.file + ".tmp"
	if os.WriteFile(tmp, b, 0600) == nil {
		_ = os.Rename(tmp, s.file)
	}
}
func (s *Store) logChange(kind string, v any) {
	s.Seq++
	b, _ := json.Marshal(v)
	s.Changes = append(s.Changes, Change{Seq: s.Seq, Kind: kind, Data: b, At: time.Now().Unix()})
	if len(s.Changes) > 5000 {
		s.Changes = s.Changes[len(s.Changes)-5000:]
	}
}

func hashPass(p string) string {
	h := sha256.Sum256([]byte("order-salt:" + p))
	return hex.EncodeToString(h[:])
}
func randToken() string {
	b := make([]byte, 24)
	_, _ = rand.Read(b)
	return hex.EncodeToString(b)
}
func haversine(lat1, lng1, lat2, lng2 float64) float64 { // meters
	const R = 6371000.0
	p := math.Pi / 180
	a := math.Sin((lat2-lat1)*p/2)*math.Sin((lat2-lat1)*p/2) +
		math.Cos(lat1*p)*math.Cos(lat2*p)*math.Sin((lng2-lng1)*p/2)*math.Sin((lng2-lng1)*p/2)
	return 2 * R * math.Asin(math.Sqrt(a))
}

// ---------- Server ----------
type Server struct {
	cfg     Config
	cfgPath string
	store   *Store
	started time.Time
}

func writeJSON(w http.ResponseWriter, code int, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(v)
}
func errJSON(w http.ResponseWriter, code int, msg string) {
	writeJSON(w, code, map[string]any{"ok": false, "error": msg})
}
func decode(r *http.Request, v any) bool {
	if r.Body == nil {
		return false
	}
	return json.NewDecoder(r.Body).Decode(v) == nil
}

func (s *Server) auth(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		if s.cfg.APIKey != "" && r.Header.Get("X-Api-Key") != s.cfg.APIKey {
			errJSON(w, 401, "invalid api key")
			return
		}
		next(w, r)
	}
}

// standby rejects order mutations (primary/standby anti-split-brain)
func (s *Server) writeGuard(next http.HandlerFunc) http.HandlerFunc {
	return s.auth(func(w http.ResponseWriter, r *http.Request) {
		if s.cfg.Role == "standby" {
			errJSON(w, 503, "standby backend: writes rejected, promote first")
			return
		}
		next(w, r)
	})
}

func (s *Server) riderFromToken(r *http.Request) *Rider {
	tok := strings.TrimPrefix(r.Header.Get("Authorization"), "Bearer ")
	if tok == "" {
		return nil
	}
	phone, ok := s.store.Tokens[tok]
	if !ok {
		return nil
	}
	return s.store.Riders[phone]
}

func (s *Server) routes() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("/", func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/" {
			errJSON(w, 404, "not found")
			return
		}
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		_, _ = w.Write([]byte(consoleHTML))
	})
	mux.HandleFunc("/api/health", func(w http.ResponseWriter, r *http.Request) {
		writeJSON(w, 200, map[string]any{"ok": true, "role": s.cfg.Role,
			"hostname": s.cfg.Hostname, "uptime_s": int(time.Since(s.started).Seconds()),
			"strategy": s.cfg.SwitchStrategy, "threshold_ms": s.cfg.LatencyThreshMs})
	})
	mux.HandleFunc("/api/orders", s.auth(s.handleOrders))
	mux.HandleFunc("/api/orders/simulate", s.writeGuard(s.simulate))
	mux.HandleFunc("/api/orders/action", s.writeGuard(s.orderAction))
	mux.HandleFunc("/api/riders/register", s.writeGuard(s.register))
	mux.HandleFunc("/api/riders/login", s.auth(s.login))
	mux.HandleFunc("/api/riders", s.auth(s.listRiders))
	mux.HandleFunc("/api/riders/review", s.auth(s.reviewRider))
	mux.HandleFunc("/api/location", s.writeGuard(s.reportLocation))
	mux.HandleFunc("/api/stats", s.auth(s.stats))
	mux.HandleFunc("/api/config", s.auth(s.handleConfig))
	mux.HandleFunc("/api/promote", s.auth(s.promote))
	mux.HandleFunc("/api/sync/changes", s.auth(s.syncChanges))
	return mux
}

func (s *Server) handleOrders(w http.ResponseWriter, r *http.Request) {
	s.store.mu.Lock()
	defer s.store.mu.Unlock()
	list := make([]*Order, 0, len(s.store.Orders))
	for _, o := range s.store.Orders {
		if st := r.URL.Query().Get("status"); st == "" || o.Status == st {
			list = append(list, o)
		}
	}
	sort.Slice(list, func(i, j int) bool { return list[i].CreatedAt > list[j].CreatedAt })
	writeJSON(w, 200, map[string]any{"ok": true, "orders": list})
}

func (s *Server) simulate(w http.ResponseWriter, r *http.Request) {
	var in struct {
		Merchant     string  `json:"merchant"`
		MerchantAddr string  `json:"merchant_addr"`
		CustomerAddr string  `json:"customer_addr"`
		FeeCents     int64   `json:"fee_cents"`
		MLat         float64 `json:"merchant_lat"`
		MLng         float64 `json:"merchant_lng"`
		CLat         float64 `json:"customer_lat"`
		CLng         float64 `json:"customer_lng"`
	}
	_ = decode(r, &in)
	if in.Merchant == "" {
		in.Merchant = "示例商家"
	}
	if in.MerchantAddr == "" {
		in.MerchantAddr = "商家地址"
	}
	if in.CustomerAddr == "" {
		in.CustomerAddr = "顾客地址"
	}
	if in.FeeCents <= 0 {
		in.FeeCents = 600
	}
	if in.MLat == 0 && in.MLng == 0 {
		in.MLat, in.MLng = 31.2304, 121.4737
	}
	if in.CLat == 0 && in.CLng == 0 {
		in.CLat, in.CLng = 31.2404, 121.4837
	}
	s.store.mu.Lock()
	defer s.store.mu.Unlock()
	s.store.OrderSeq++
	now := time.Now().Unix()
	o := &Order{ID: fmt.Sprintf("ORD-%d-%04d", now, s.store.OrderSeq),
		Merchant: in.Merchant, MerchantAddr: in.MerchantAddr, CustomerAddr: in.CustomerAddr,
		MLat: in.MLat, MLng: in.MLng, CLat: in.CLat, CLng: in.CLng,
		FeeCents: in.FeeCents, Status: "pending", Version: 1, CreatedAt: now, UpdatedAt: now}
	s.store.Orders[o.ID] = o
	s.store.logChange("order", o)
	s.store.persist()
	writeJSON(w, 200, map[string]any{"ok": true, "order": o})
}

// state machine: pending->grabbed->picked->delivered; grabbed->pending(release); grabbed|picked->exception
var transitions = map[string]map[string]string{
	"grab":      {"pending": "grabbed"},
	"pickup":    {"grabbed": "picked"},
	"deliver":   {"picked": "delivered"},
	"release":   {"grabbed": "pending"},
	"exception": {"grabbed": "exception", "picked": "exception"},
	"cancel":    {"pending": "cancelled", "exception": "cancelled"},
}

func (s *Server) orderAction(w http.ResponseWriter, r *http.Request) {
	var in struct {
		OrderID string `json:"order_id"`
		Action  string `json:"action"`
		RiderID string `json:"rider_id"`
		Note    string `json:"note"`
	}
	if !decode(r, &in) || in.OrderID == "" || in.Action == "" {
		errJSON(w, 400, "order_id and action required")
		return
	}
	trans, ok := transitions[in.Action]
	if !ok {
		errJSON(w, 400, "unknown action")
		return
	}
	s.store.mu.Lock()
	defer s.store.mu.Unlock()
	o, ok := s.store.Orders[in.OrderID]
	if !ok {
		errJSON(w, 404, "order not found")
		return
	}
	next, ok := trans[o.Status]
	if !ok {
		errJSON(w, 409, fmt.Sprintf("cannot %s order in status %s", in.Action, o.Status))
		return
	}
	if in.Action == "grab" {
		if in.RiderID == "" {
			errJSON(w, 400, "rider_id required for grab")
			return
		}
		o.RiderID = in.RiderID
	}
	if in.Action == "release" {
		o.RiderID = ""
	}
	if in.Note != "" {
		o.Note = in.Note
	}
	o.Status = next
	o.Version++
	o.UpdatedAt = time.Now().Unix()
	s.store.logChange("order", o)
	s.store.persist()
	writeJSON(w, 200, map[string]any{"ok": true, "order": o})
}

func (s *Server) register(w http.ResponseWriter, r *http.Request) {
	var in struct {
		Phone    string `json:"phone"`
		Name     string `json:"name"`
		Password string `json:"password"`
	}
	if !decode(r, &in) || in.Phone == "" || in.Name == "" || len(in.Password) < 6 {
		errJSON(w, 400, "phone, name and password(>=6) required")
		return
	}
	s.store.mu.Lock()
	defer s.store.mu.Unlock()
	if _, exists := s.store.Riders[in.Phone]; exists {
		errJSON(w, 409, "phone already registered")
		return
	}
	rider := &Rider{ID: "rider-" + in.Phone, Phone: in.Phone, Name: in.Name,
		PassHash: hashPass(in.Password), Status: "pending", CreatedAt: time.Now().Unix()}
	s.store.Riders[in.Phone] = rider
	s.store.logChange("rider", map[string]any{"phone": in.Phone, "status": "pending"})
	s.store.persist()
	writeJSON(w, 200, map[string]any{"ok": true, "rider_id": rider.ID, "status": "pending",
		"message": "registered, waiting for admin approval"})
}

func (s *Server) login(w http.ResponseWriter, r *http.Request) {
	var in struct {
		Phone    string `json:"phone"`
		Password string `json:"password"`
	}
	if !decode(r, &in) || in.Phone == "" || in.Password == "" {
		errJSON(w, 400, "phone and password required")
		return
	}
	s.store.mu.Lock()
	defer s.store.mu.Unlock()
	rider, ok := s.store.Riders[in.Phone]
	if !ok || rider.PassHash != hashPass(in.Password) {
		errJSON(w, 401, "wrong phone or password")
		return
	}
	if rider.Status != "approved" {
		errJSON(w, 403, "rider not approved: "+rider.Status)
		return
	}
	tok := randToken()
	s.store.Tokens[tok] = in.Phone
	rider.Online = true
	s.store.persist()
	writeJSON(w, 200, map[string]any{"ok": true, "token": tok, "rider_id": rider.ID, "name": rider.Name})
}

func (s *Server) listRiders(w http.ResponseWriter, r *http.Request) {
	s.store.mu.Lock()
	defer s.store.mu.Unlock()
	type pub struct {
		ID     string `json:"id"`
		Phone  string `json:"phone"`
		Name   string `json:"name"`
		Status string `json:"status"`
		Online bool   `json:"online"`
	}
	list := []pub{}
	for _, rd := range s.store.Riders {
		list = append(list, pub{rd.ID, rd.Phone, rd.Name, rd.Status, rd.Online})
	}
	writeJSON(w, 200, map[string]any{"ok": true, "riders": list})
}

func (s *Server) reviewRider(w http.ResponseWriter, r *http.Request) {
	var in struct {
		Phone  string `json:"phone"`
		Status string `json:"status"` // approved|disabled|pending
	}
	if !decode(r, &in) || in.Phone == "" ||
		(in.Status != "approved" && in.Status != "disabled" && in.Status != "pending") {
		errJSON(w, 400, "phone and valid status required")
		return
	}
	s.store.mu.Lock()
	defer s.store.mu.Unlock()
	rider, ok := s.store.Riders[in.Phone]
	if !ok {
		errJSON(w, 404, "rider not found")
		return
	}
	rider.Status = in.Status
	if in.Status == "disabled" {
		rider.Online = false
		for t, p := range s.store.Tokens {
			if p == in.Phone {
				delete(s.store.Tokens, t)
			}
		}
	}
	s.store.logChange("rider", map[string]any{"phone": in.Phone, "status": in.Status})
	s.store.persist()
	writeJSON(w, 200, map[string]any{"ok": true, "phone": in.Phone, "status": in.Status})
}

func (s *Server) reportLocation(w http.ResponseWriter, r *http.Request) {
	var in struct {
		RiderID string  `json:"rider_id"`
		OrderID string  `json:"order_id"`
		Lat     float64 `json:"lat"`
		Lng     float64 `json:"lng"`
		Speed   float64 `json:"speed_kmh"`
	}
	if !decode(r, &in) || in.RiderID == "" || (in.Lat == 0 && in.Lng == 0) ||
		in.Lat < -90 || in.Lat > 90 || in.Lng < -180 || in.Lng > 180 {
		errJSON(w, 400, "rider_id and valid lat/lng required")
		return
	}
	if in.Speed <= 0 {
		in.Speed = 25
	}
	s.store.mu.Lock()
	defer s.store.mu.Unlock()
	loc := &Location{RiderID: in.RiderID, Lat: in.Lat, Lng: in.Lng, Speed: in.Speed, At: time.Now().Unix()}
	s.store.Locations[in.RiderID] = loc
	s.store.persist()
	resp := map[string]any{"ok": true, "location": loc}
	if in.OrderID != "" {
		if o, ok := s.store.Orders[in.OrderID]; ok {
			dM := haversine(in.Lat, in.Lng, o.MLat, o.MLng)
			dC := haversine(in.Lat, in.Lng, o.CLat, o.CLng)
			target, dist := "merchant", dM
			if o.Status == "picked" {
				target, dist = "customer", dC
			}
			resp["distance_to_merchant_m"] = int(dM)
			resp["distance_to_customer_m"] = int(dC)
			resp["target"] = target
			resp["eta_minutes"] = int(math.Ceil(dist / 1000 / in.Speed * 60))
		} else {
			errJSON(w, 404, "order not found")
			return
		}
	}
	writeJSON(w, 200, resp)
}

func (s *Server) stats(w http.ResponseWriter, r *http.Request) {
	s.store.mu.Lock()
	defer s.store.mu.Unlock()
	byStatus := map[string]int{}
	var income int64
	now := time.Now().Unix()
	staleLoc := 0
	for _, o := range s.store.Orders {
		byStatus[o.Status]++
		if o.Status == "delivered" {
			income += o.FeeCents
		}
	}
	for _, l := range s.store.Locations {
		if now-l.At > 60 {
			staleLoc++
		}
	}
	writeJSON(w, 200, map[string]any{"ok": true, "orders_by_status": byStatus,
		"total_orders": len(s.store.Orders), "riders": len(s.store.Riders),
		"delivered_income_cents": income, "stale_location_riders": staleLoc,
		"role": s.cfg.Role, "seq": s.store.Seq})
}

func (s *Server) handleConfig(w http.ResponseWriter, r *http.Request) {
	if r.Method == http.MethodGet {
		c := s.cfg
		if c.APIKey != "" {
			c.APIKey = "***"
		}
		if c.TsnetAuthKey != "" {
			c.TsnetAuthKey = "***" + c.TsnetAuthKey[max(0, len(c.TsnetAuthKey)-4):]
		}
		if c.CloudflareToken != "" {
			c.CloudflareToken = "***"
		}
		writeJSON(w, 200, map[string]any{"ok": true, "config": c})
		return
	}
	body, _ := io.ReadAll(r.Body)
	var in Config
	var raw map[string]json.RawMessage
	if json.Unmarshal(body, &in) != nil || json.Unmarshal(body, &raw) != nil {
		errJSON(w, 400, "invalid json")
		return
	}
	if in.Port != 0 && (in.Port < 1 || in.Port > 65535) {
		errJSON(w, 400, "invalid port")
		return
	}
	if in.LatencyThreshMs != 0 && (in.LatencyThreshMs < 50 || in.LatencyThreshMs > 10000) {
		errJSON(w, 400, "latency_threshold_ms must be 50..10000")
		return
	}
	if in.SwitchStrategy != "" && in.SwitchStrategy != "auto" &&
		in.SwitchStrategy != "tsnet" && in.SwitchStrategy != "cloudflare" {
		errJSON(w, 400, "invalid switch_strategy")
		return
	}
	// merge non-empty fields
	if in.Hostname != "" {
		s.cfg.Hostname = in.Hostname
	}
	if in.Port != 0 {
		s.cfg.Port = in.Port
	}
	if in.Role == "primary" || in.Role == "standby" {
		s.cfg.Role = in.Role
	}
	if in.APIKey != "" && in.APIKey != "***" {
		s.cfg.APIKey = in.APIKey
	}
	if in.TsnetAuthKey != "" && !strings.HasPrefix(in.TsnetAuthKey, "***") {
		s.cfg.TsnetAuthKey = in.TsnetAuthKey
	}
	if in.CloudflareToken != "" && in.CloudflareToken != "***" {
		s.cfg.CloudflareToken = in.CloudflareToken
	}
	if in.SwitchStrategy != "" {
		s.cfg.SwitchStrategy = in.SwitchStrategy
	}
	if in.LatencyThreshMs != 0 {
		s.cfg.LatencyThreshMs = in.LatencyThreshMs
	}
	if _, present := raw["tsnet_enabled"]; present {
		s.cfg.TsnetEnabled = in.TsnetEnabled
	}
	if err := saveConfig(s.cfgPath, s.cfg); err != nil {
		errJSON(w, 500, "save config failed: "+err.Error())
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true, "message": "saved; restart to apply hostname/port/authkey changes"})
}

func (s *Server) promote(w http.ResponseWriter, r *http.Request) {
	s.cfg.Role = "primary"
	_ = saveConfig(s.cfgPath, s.cfg)
	writeJSON(w, 200, map[string]any{"ok": true, "role": "primary"})
}

func (s *Server) syncChanges(w http.ResponseWriter, r *http.Request) {
	since, _ := strconv.ParseInt(r.URL.Query().Get("since"), 10, 64)
	s.store.mu.Lock()
	defer s.store.mu.Unlock()
	out := []Change{}
	for _, c := range s.store.Changes {
		if c.Seq > since {
			out = append(out, c)
		}
	}
	writeJSON(w, 200, map[string]any{"ok": true, "seq": s.store.Seq, "changes": out})
}

func startCloudflared(token string) {
	if token == "" {
		return
	}
	name := "cloudflared"
	if runtime.GOOS == "windows" {
		name = "cloudflared.exe"
	}
	exe, _ := os.Executable()
	local := filepath.Join(filepath.Dir(exe), name)
	path := local
	if _, err := os.Stat(local); err != nil {
		p, err2 := exec.LookPath(name)
		if err2 != nil {
			log.Printf("[cloudflare] token configured but %s not found next to exe or in PATH; tunnel not started", name)
			return
		}
		path = p
	}
	cmd := exec.Command(path, "tunnel", "run", "--token", token)
	cmd.Stdout, cmd.Stderr = os.Stdout, os.Stderr
	if err := cmd.Start(); err != nil {
		log.Printf("[cloudflare] start failed: %v", err)
		return
	}
	log.Printf("[cloudflare] tunnel started pid=%d", cmd.Process.Pid)
	go func() { _ = cmd.Wait(); log.Printf("[cloudflare] tunnel exited") }()
}

func main() {
	cfgPath := "config.yaml"
	if len(os.Args) > 1 {
		cfgPath = os.Args[1]
	}
	cfg := loadConfig(cfgPath)
	if _, err := os.Stat(cfgPath); os.IsNotExist(err) {
		_ = saveConfig(cfgPath, cfg)
		log.Printf("wrote default %s (change api_key!)", cfgPath)
	}
	srv := &Server{cfg: cfg, cfgPath: cfgPath, store: newStore(cfg.DataFile), started: time.Now()}
	handler := srv.routes()
	addr := fmt.Sprintf(":%d", cfg.Port)

	// Local listener (always, for console + LAN + cloudflared origin)
	ln, err := net.Listen("tcp", addr)
	if err != nil {
		log.Fatalf("listen %s: %v", addr, err)
	}
	go func() {
		log.Printf("[http] local console http://127.0.0.1:%d role=%s", cfg.Port, cfg.Role)
		log.Fatal(http.Serve(ln, handler))
	}()

	startCloudflared(cfg.CloudflareToken)

	// tsnet embedded node (primary channel)
	if cfg.TsnetEnabled && cfg.TsnetAuthKey != "" {
		ts := &tsnet.Server{Hostname: cfg.Hostname, AuthKey: cfg.TsnetAuthKey,
			Dir: "tsnet-state"}
		tln, err := ts.Listen("tcp", addr)
		if err != nil {
			log.Printf("[tsnet] listen failed, local only: %v", err)
		} else {
			log.Printf("[tsnet] node %s listening on tailnet %s", cfg.Hostname, addr)
			log.Fatal(http.Serve(tln, handler))
		}
	} else {
		log.Printf("[tsnet] no AuthKey configured; set tsnet_auth_key in %s to join tailnet", cfgPath)
	}
	select {} // keep local server running
}
