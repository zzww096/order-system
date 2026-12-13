package main

const consoleHTML = `<!doctype html><html lang="zh"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>订单系统后端控制台</title>
<style>body{font-family:system-ui,sans-serif;margin:20px;max-width:900px}button{padding:6px 14px;margin:4px}
input,select{padding:6px;margin:4px}table{border-collapse:collapse;width:100%}td,th{border:1px solid #ccc;padding:6px}
nav button.active{background:#333;color:#fff}.card{border:1px solid #ddd;border-radius:8px;padding:16px;margin:12px 0}</style></head>
<body><h2>订单系统后端控制台</h2>
<div>API Key: <input id="key" type="password" placeholder="X-Api-Key"> <button onclick="saveKey()">保存</button>
<span id="health"></span></div>
<nav><button data-t="orders" class="active">订单</button><button data-t="riders">骑手</button>
<button data-t="stats">统计</button><button data-t="settings">⚙ 设置</button></nav>
<section id="tab-orders" class="card"><button onclick="simulate()">模拟顾客下单</button>
<button onclick="loadOrders()">刷新</button><table><thead><tr><th>订单</th><th>商家</th><th>状态</th><th>骑手</th><th>操作</th></tr></thead>
<tbody id="orders"></tbody></table></section>
<section id="tab-riders" class="card" hidden><button onclick="loadRiders()">刷新</button>
<table><thead><tr><th>姓名</th><th>手机</th><th>状态</th><th>操作</th></tr></thead><tbody id="riders"></tbody></table></section>
<section id="tab-stats" class="card" hidden><pre id="stats"></pre><button onclick="loadStats()">刷新</button></section>
<section id="tab-settings" class="card" hidden><h3>后端配置</h3>
<label>主机名 <input id="cfg-hostname"></label><br>
<label>端口 <input id="cfg-port" type="number"></label><br>
<label>角色 <select id="cfg-role"><option>primary</option><option>standby</option></select></label><br>
<label>启用 tsnet <input id="cfg-tsnet" type="checkbox"></label><br>
<label>tsnet AuthKey <input id="cfg-authkey" type="password" placeholder="留空不修改"></label><br>
<label>Cloudflare Token <input id="cfg-cftoken" type="password" placeholder="留空不修改"></label><br>
<label>切换策略 <select id="cfg-strategy"><option>auto</option><option>tsnet</option><option>cloudflare</option></select></label><br>
<label>延迟阈值 ms <input id="cfg-threshold" type="number" value="600"></label>
<p>直连10-30ms / DERP中继150-300ms继续用 / 断开或超阈值才切Cloudflare(约500ms)</p>
<button onclick="saveConfig()">保存配置</button> <button onclick="promote()">提升为主后端</button>
<span id="cfg-msg"></span></section>
<script>
const $=id=>document.getElementById(id);
$('key').value=localStorage.getItem('apikey')||'';
function saveKey(){localStorage.setItem('apikey',$('key').value);refresh()}
async function api(p,m,b){const r=await fetch(p,{method:m||'GET',headers:{'X-Api-Key':$('key').value,'Content-Type':'application/json'},body:b?JSON.stringify(b):undefined});return r.json()}
document.querySelectorAll('nav button').forEach(b=>b.onclick=()=>{document.querySelectorAll('nav button').forEach(x=>x.classList.remove('active'));b.classList.add('active');
['orders','riders','stats','settings'].forEach(t=>$('tab-'+t).hidden=t!==b.dataset.t);refresh()});
async function refresh(){const h=await (await fetch('/api/health')).json();
$('health').textContent=' 角色:'+h.role+' 主机:'+h.hostname+' 策略:'+h.strategy+' 阈值:'+h.threshold_ms+'ms';
loadOrders();loadRiders();loadStats();loadConfig()}
async function loadOrders(){const d=await api('/api/orders');if(!d.ok){$('orders').innerHTML='<tr><td colspan=5>'+d.error+'</td></tr>';return}
$('orders').innerHTML=d.orders.map(o=>'<tr><td>'+o.id+'</td><td>'+o.merchant+'</td><td>'+o.status+'</td><td>'+(o.rider_id||'')+
'</td><td>'+['grab','pickup','deliver','release','exception','cancel'].map(a=>'<button onclick="act(\''+o.id+'\',\''+a+'\')">'+a+'</button>').join('')+'</td></tr>').join('')}
async function act(id,a){const d=await api('/api/orders/action','POST',{order_id:id,action:a,rider_id:'rider-demo'});if(!d.ok)alert(d.error);loadOrders()}
async function simulate(){await api('/api/orders/simulate','POST',{});loadOrders()}
async function loadRiders(){const d=await api('/api/riders');if(!d.ok)return;
$('riders').innerHTML=d.riders.map(r=>'<tr><td>'+r.name+'</td><td>'+r.phone+'</td><td>'+r.status+'</td><td>'+
'<button onclick="review(\''+r.phone+'\',\'approved\')">通过</button><button onclick="review(\''+r.phone+'\',\'disabled\')">禁用</button></td></tr>').join('')}
async function review(p,s){await api('/api/riders/review','POST',{phone:p,status:s});loadRiders()}
async function loadStats(){const d=await api('/api/stats');$('stats').textContent=JSON.stringify(d,null,2)}
async function loadConfig(){const d=await api('/api/config');if(!d.ok)return;const c=d.config;
$('cfg-hostname').value=c.hostname;$('cfg-port').value=c.port;$('cfg-role').value=c.role;
$('cfg-tsnet').checked=c.tsnet_enabled;$('cfg-strategy').value=c.switch_strategy;$('cfg-threshold').value=c.latency_threshold_ms}
async function saveConfig(){const d=await api('/api/config','POST',{hostname:$('cfg-hostname').value,port:+$('cfg-port').value,
role:$('cfg-role').value,tsnet_enabled:$('cfg-tsnet').checked,tsnet_auth_key:$('cfg-authkey').value,
cloudflare_token:$('cfg-cftoken').value,switch_strategy:$('cfg-strategy').value,latency_threshold_ms:+$('cfg-threshold').value});
$('cfg-msg').textContent=d.ok?d.message:d.error;refresh()}
async function promote(){await api('/api/promote','POST',{});refresh()}
refresh();
</script></body></html>`
