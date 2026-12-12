package com.ordersystem.client

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.ordersystem.shared.CreateOrderItem
import com.ordersystem.shared.CreateOrderRequest
import com.ordersystem.shared.Order
import com.ordersystem.shared.Product
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = SettingsStore(applicationContext)
        setContent {
            MaterialTheme {
                OrderApp(store)
            }
        }
    }
}

private enum class Tab(val label: String, val glyph: String) {
    PRODUCTS("商品", "商"),
    CART("购物车", "车"),
    ORDERS("我的订单", "单"),
    SETTINGS("设置", "设"),
}

private fun friendlyError(e: Exception): String =
    if (e is ApiException) e.message ?: "请求失败，请稍后重试。"
    else "请求失败，请检查网络与服务端状态后重试。（${e.javaClass.simpleName}）"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OrderApp(store: SettingsStore) {
    val scope = rememberCoroutineScope()

    var settings by remember { mutableStateOf(store.load()) }
    var tab by remember {
        mutableStateOf(if (settings.isConfigured) Tab.PRODUCTS else Tab.SETTINGS)
    }
    var message by remember { mutableStateOf<String?>(null) }

    var products by remember { mutableStateOf<List<Product>>(emptyList()) }
    var productsLoaded by remember { mutableStateOf(false) }
    var productsLoading by remember { mutableStateOf(false) }
    var productsError by remember { mutableStateOf<String?>(null) }

    var orders by remember { mutableStateOf<List<Order>>(emptyList()) }
    var ordersLoading by remember { mutableStateOf(false) }
    var ordersError by remember { mutableStateOf<String?>(null) }

    var placingOrder by remember { mutableStateOf(false) }

    // productId -> quantity
    val cart = remember { mutableStateMapOf<Long, Int>() }

    fun client() = ApiClient(settings.baseUrl, settings.apiKey)

    fun refreshProducts() {
        if (!settings.isConfigured || productsLoading) return
        scope.launch {
            productsLoading = true
            productsError = null
            try {
                products = client().products()
                productsLoaded = true
            } catch (e: Exception) {
                productsError = friendlyError(e)
            } finally {
                productsLoading = false
            }
        }
    }

    fun refreshOrders() {
        if (!settings.isConfigured || ordersLoading) return
        scope.launch {
            ordersLoading = true
            ordersError = null
            try {
                orders = client().orders()
            } catch (e: Exception) {
                ordersError = friendlyError(e)
            } finally {
                ordersLoading = false
            }
        }
    }

    fun setCartQuantity(productId: Long, quantity: Int) {
        if (quantity <= 0) cart.remove(productId) else cart[productId] = quantity
    }

    fun placeOrder(customerName: String, phone: String, note: String) {
        if (placingOrder || cart.isEmpty()) return
        val items = cart.entries
            .sortedBy { it.key }
            .map { (productId, quantity) -> CreateOrderItem(productId, quantity) }
        scope.launch {
            placingOrder = true
            try {
                val order = client().createOrder(
                    CreateOrderRequest(
                        customerName = customerName,
                        phone = phone,
                        note = note,
                        items = items,
                    )
                )
                cart.clear()
                message = "下单成功！订单号 ${order.id}，合计 ${formatCents(order.totalCents.toLong())}。"
                tab = Tab.ORDERS
            } catch (e: Exception) {
                message = "下单失败：${friendlyError(e)}"
            } finally {
                placingOrder = false
            }
        }
    }

    LaunchedEffect(tab) {
        when (tab) {
            Tab.PRODUCTS -> if (!productsLoaded) refreshProducts()
            Tab.ORDERS -> refreshOrders()
            else -> Unit
        }
    }

    val cartItems: List<Pair<Product, Int>> = products
        .mapNotNull { product -> cart[product.id]?.let { quantity -> product to quantity } }
    val cartCount = cart.values.sum()
    val cartTotalCents = cartItems.sumOf { (product, quantity) ->
        product.priceCents.toLong() * quantity
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("订单客户端") })
        },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { item ->
                    NavigationBarItem(
                        selected = tab == item,
                        onClick = { tab = item },
                        icon = { Text(item.glyph) },
                        label = {
                            Text(
                                if (item == Tab.CART && cartCount > 0) {
                                    "${item.label}($cartCount)"
                                } else {
                                    item.label
                                }
                            )
                        },
                    )
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            message?.let { text ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(text, modifier = Modifier.weight(1f))
                        TextButton(onClick = { message = null }) { Text("关闭") }
                    }
                }
            }

            when (tab) {
                Tab.PRODUCTS -> ProductsScreen(
                    configured = settings.isConfigured,
                    products = products,
                    cart = cart,
                    loading = productsLoading,
                    error = productsError,
                    onRefresh = { refreshProducts() },
                    onQuantityChange = { product, quantity ->
                        setCartQuantity(product.id, quantity)
                    },
                    onGoSettings = { tab = Tab.SETTINGS },
                )

                Tab.CART -> CartScreen(
                    items = cartItems,
                    totalCents = cartTotalCents,
                    placingOrder = placingOrder,
                    onQuantityChange = { product, quantity ->
                        setCartQuantity(product.id, quantity)
                    },
                    onPlaceOrder = { name, phone, note -> placeOrder(name, phone, note) },
                    onGoProducts = { tab = Tab.PRODUCTS },
                )

                Tab.ORDERS -> OrdersScreen(
                    configured = settings.isConfigured,
                    orders = orders,
                    loading = ordersLoading,
                    error = ordersError,
                    onRefresh = { refreshOrders() },
                    onGoSettings = { tab = Tab.SETTINGS },
                )

                Tab.SETTINGS -> SettingsScreen(
                    initial = settings,
                    onSave = { saved ->
                        store.save(saved)
                        settings = saved
                        // 换了服务端后旧数据作废，下次进入对应页签自动重新拉取。
                        products = emptyList()
                        productsLoaded = false
                        productsError = null
                        orders = emptyList()
                        ordersError = null
                        cart.clear()
                        message = "设置已保存。"
                    },
                )
            }
        }
    }
}

@Composable
private fun ProductsScreen(
    configured: Boolean,
    products: List<Product>,
    cart: Map<Long, Int>,
    loading: Boolean,
    error: String?,
    onRefresh: () -> Unit,
    onQuantityChange: (Product, Int) -> Unit,
    onGoSettings: () -> Unit,
) {
    if (!configured) {
        NotConfiguredPrompt(onGoSettings)
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "商品",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(onClick = onRefresh, enabled = !loading) {
                    Text(if (loading) "刷新中…" else "刷新")
                }
            }
        }

        if (loading && products.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(12.dp))
                        Text("正在加载商品…")
                    }
                }
            }
        }

        error?.let { text ->
            item { ErrorCard(text = text, onRetry = onRefresh) }
        }

        if (!loading && error == null && products.isEmpty()) {
            item {
                Text(
                    "暂无商品。服务端添加商品后点「刷新」即可看到。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        items(
            products.sortedWith(compareBy<Product> { it.category }.thenBy { it.name }),
            key = { it.id },
        ) { product ->
            ProductCard(
                product = product,
                quantityInCart = cart[product.id] ?: 0,
                onQuantityChange = { quantity -> onQuantityChange(product, quantity) },
            )
        }
    }
}

@Composable
private fun ProductCard(
    product: Product,
    quantityInCart: Int,
    onQuantityChange: (Int) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    product.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (product.category.isNotBlank()) {
                    Text(
                        product.category,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            if (product.description.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    product.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        formatCents(product.priceCents.toLong()),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        if (product.stock > 0) "库存 ${product.stock}" else "已售罄",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (quantityInCart == 0) {
                    Button(
                        onClick = { onQuantityChange(1) },
                        enabled = product.stock > 0,
                    ) {
                        Text("加入购物车")
                    }
                } else {
                    QuantitySelector(
                        quantity = quantityInCart,
                        maxQuantity = product.stock,
                        onQuantityChange = onQuantityChange,
                    )
                }
            }
        }
    }
}

@Composable
private fun QuantitySelector(
    quantity: Int,
    maxQuantity: Int,
    onQuantityChange: (Int) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = { onQuantityChange(quantity - 1) }) { Text("−") }
        Text(
            quantity.toString(),
            modifier = Modifier.padding(horizontal = 12.dp),
            fontWeight = FontWeight.Bold,
        )
        OutlinedButton(
            onClick = { onQuantityChange(quantity + 1) },
            enabled = quantity < maxQuantity,
        ) { Text("+") }
    }
}

@Composable
private fun CartScreen(
    items: List<Pair<Product, Int>>,
    totalCents: Long,
    placingOrder: Boolean,
    onQuantityChange: (Product, Int) -> Unit,
    onPlaceOrder: (name: String, phone: String, note: String) -> Unit,
    onGoProducts: () -> Unit,
) {
    var customerName by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var formError by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                "购物车",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
        }

        if (items.isEmpty()) {
            item {
                Column {
                    Text(
                        "购物车是空的，先去商品页挑几件吧。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = onGoProducts) { Text("去逛商品") }
                }
            }
        } else {
            items(items, key = { it.first.id }) { (product, quantity) ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(product.name, fontWeight = FontWeight.Bold)
                                Text(
                                    "${formatCents(product.priceCents.toLong())} × $quantity",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                formatCents(product.priceCents.toLong() * quantity),
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            QuantitySelector(
                                quantity = quantity,
                                maxQuantity = product.stock,
                                onQuantityChange = { newQuantity ->
                                    onQuantityChange(product, newQuantity)
                                },
                            )
                        }
                    }
                }
            }

            item {
                HorizontalDivider()
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text("合计", modifier = Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    Text(
                        formatCents(totalCents),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("收货信息", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = customerName,
                        onValueChange = { customerName = it },
                        label = { Text("姓名") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = phone,
                        onValueChange = { phone = it },
                        label = { Text("电话") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        label = { Text("备注（选填）") },
                        modifier = Modifier.fillMaxWidth(),
                    )

                    formError?.let { text ->
                        Text(text, color = MaterialTheme.colorScheme.error)
                    }

                    Button(
                        onClick = {
                            formError = when {
                                customerName.isBlank() -> "请填写姓名。"
                                phone.isBlank() -> "请填写电话。"
                                else -> null
                            }
                            if (formError == null) {
                                onPlaceOrder(customerName.trim(), phone.trim(), note.trim())
                            }
                        },
                        enabled = !placingOrder,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (placingOrder) "下单中…" else "提交订单")
                    }
                }
            }
        }
    }
}

@Composable
private fun OrdersScreen(
    configured: Boolean,
    orders: List<Order>,
    loading: Boolean,
    error: String?,
    onRefresh: () -> Unit,
    onGoSettings: () -> Unit,
) {
    if (!configured) {
        NotConfiguredPrompt(onGoSettings)
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "我的订单",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(onClick = onRefresh, enabled = !loading) {
                    Text(if (loading) "刷新中…" else "刷新")
                }
            }
        }

        if (loading && orders.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(12.dp))
                        Text("正在加载订单…")
                    }
                }
            }
        }

        error?.let { text ->
            item { ErrorCard(text = text, onRetry = onRefresh) }
        }

        if (!loading && error == null && orders.isEmpty()) {
            item {
                Text(
                    "还没有订单。去商品页下单后，订单会显示在这里。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        items(orders.sortedByDescending { it.id }, key = { it.id }) { order ->
            OrderCard(order)
        }
    }
}

@Composable
private fun OrderCard(order: Order) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "订单 #${order.id}",
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    order.status.label,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "${order.customerName} · ${order.phone}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val createdAtText = formatCreatedAt(order.createdAt)
            if (createdAtText.isNotBlank()) {
                Text(
                    createdAtText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (order.note.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text("备注：${order.note}", style = MaterialTheme.typography.bodyMedium)
            }

            Spacer(Modifier.height(8.dp))
            HorizontalDivider()
            Spacer(Modifier.height(8.dp))

            order.items.forEach { item ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "${item.productName} × ${item.quantity}",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        formatCents(item.unitPriceCents.toLong() * item.quantity),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Spacer(Modifier.height(4.dp))
            }

            Row(modifier = Modifier.fillMaxWidth()) {
                Text("合计", modifier = Modifier.weight(1f), fontWeight = FontWeight.Bold)
                Text(
                    formatCents(order.totalCents.toLong()),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    initial: ClientSettings,
    onSave: (ClientSettings) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var baseUrl by remember(initial) { mutableStateOf(initial.baseUrl) }
    var apiKey by remember(initial) { mutableStateOf(initial.apiKey) }
    var showApiKey by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            "设置",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
        Text(
            "填写服务端 App 开启 Cloudflare Tunnel 后显示的 https 地址，以及与服务端一致的 API Key。",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )

        OutlinedTextField(
            value = baseUrl,
            onValueChange = { baseUrl = it },
            label = { Text("服务端隧道 URL") },
            placeholder = { Text("https://xxxx.trycloudflare.com") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                label = { Text("API Key") },
                singleLine = true,
                visualTransformation = if (showApiKey) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = { showApiKey = !showApiKey }) {
                Text(if (showApiKey) "隐藏" else "显示")
            }
        }

        status?.let { text ->
            Text(
                text,
                color = if (statusIsError) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                },
            )
        }

        Button(
            onClick = {
                val urlError = validateBaseUrl(baseUrl)
                when {
                    urlError != null -> {
                        status = urlError
                        statusIsError = true
                    }
                    apiKey.isBlank() -> {
                        status = "请填写 API Key（需与服务端设置一致）。"
                        statusIsError = true
                    }
                    else -> {
                        onSave(
                            ClientSettings(
                                baseUrl = baseUrl.trim().trimEnd('/'),
                                apiKey = apiKey.trim(),
                            )
                        )
                        status = "已保存，可去商品页刷新查看。"
                        statusIsError = false
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("保存")
        }

        OutlinedButton(
            onClick = {
                val urlError = validateBaseUrl(baseUrl)
                if (urlError != null) {
                    status = urlError
                    statusIsError = true
                } else if (!testing) {
                    scope.launch {
                        testing = true
                        status = "正在测试连接…"
                        statusIsError = false
                        try {
                            val health = ApiClient(baseUrl.trim().trimEnd('/'), apiKey.trim()).health()
                            status = "连接成功：${health.status}（${health.service}，服务端时间 ${health.serverTime}）"
                            statusIsError = false
                        } catch (e: Exception) {
                            status = "连接失败：${friendlyError(e)}"
                            statusIsError = true
                        } finally {
                            testing = false
                        }
                    }
                }
            },
            enabled = !testing,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (testing) "测试中…" else "测试连接")
        }
    }
}

@Composable
private fun NotConfiguredPrompt(onGoSettings: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "尚未配置服务端",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "先到「设置」页填写服务端隧道 URL 与 API Key，再回来查看。",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            Button(onClick = onGoSettings) { Text("去设置") }
        }
    }
}

@Composable
private fun ErrorCard(text: String, onRetry: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(text, color = MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onRetry) { Text("重试") }
        }
    }
}
