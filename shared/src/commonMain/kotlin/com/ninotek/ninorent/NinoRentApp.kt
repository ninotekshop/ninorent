package com.ninotek.ninorent

import com.ninotek.ninorent.platform.ioDispatcher
import com.ninotek.ninorent.platform.PlatformContext
import com.ninotek.ninorent.platform.openPrefs
import com.ninotek.ninorent.platform.LocalPlatformContext
import com.ninotek.ninorent.platform.showToast
import com.ninotek.ninorent.platform.logError
import com.ninotek.ninorent.platform.randomUuid
import androidx.compose.foundation.layout.Box
import coil3.ImageLoader
import coil3.compose.setSingletonImageLoaderFactory
import coil3.network.ktor2.KtorNetworkFetcherFactory
import com.ninotek.ninorent.platform.BackHandler
import com.ninotek.ninorent.platform.ToastHost
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Assignment
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import org.jetbrains.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ninotek.ninorent.model.BankAccountInfo
import com.ninotek.ninorent.model.CreateRentalOrderState
import com.ninotek.ninorent.model.Customer
import com.ninotek.ninorent.model.LessorInfo
import com.ninotek.ninorent.model.RentalOrder
import com.ninotek.ninorent.model.NotificationItem
import com.ninotek.ninorent.model.UserAccountStore
import com.ninotek.ninorent.model.UserRole
import com.ninotek.ninorent.model.defaultBankAccountInfo
import com.ninotek.ninorent.model.defaultDevicesList
import com.ninotek.ninorent.model.defaultLessorInfo
import com.ninotek.ninorent.model.loadBankAccountInfoFromPrefs
import com.ninotek.ninorent.model.loadLessorInfoFromPrefs
import com.ninotek.ninorent.model.saveBankAccountInfoToPrefs
import com.ninotek.ninorent.model.saveLessorInfoToPrefs
import com.ninotek.ninorent.ui.auth.ForgotPasswordScreen
import com.ninotek.ninorent.ui.auth.LoginScreen
import com.ninotek.ninorent.ui.auth.RegisterScreen
import com.ninotek.ninorent.ui.auth.SplashScreen
import com.ninotek.ninorent.ui.dashboard.*
import com.ninotek.ninorent.ui.theme.NinoRentTheme
import com.ninotek.ninorent.ui.theme.PrimaryOrange
import com.ninotek.ninorent.utils.AccountAuth
import com.ninotek.ninorent.utils.LocalDataStore
import com.ninotek.ninorent.utils.NewOrderNotifier
import com.ninotek.ninorent.utils.nextOrderId
import com.ninotek.ninorent.utils.OverdueNotifier
import com.ninotek.ninorent.platform.RequestNotificationPermission
import com.ninotek.ninorent.platform.scheduleOverdueChecks
import com.ninotek.ninorent.utils.PendingSync
import com.ninotek.ninorent.utils.PhotoSync
import com.ninotek.ninorent.utils.SyncedIds
import com.ninotek.ninorent.utils.mergeLocalFirst
import com.ninotek.ninorent.utils.SupabaseManager
import com.ninotek.ninorent.utils.reconcileEquipmentStatus
import com.ninotek.ninorent.utils.updateOrdersOverdueStatus24h
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class AppScreen {
    Splash,
    Login,
    Register,
    ForgotPassword,
    Dashboard
}

enum class DashboardTab(val title: String, val icon: ImageVector) {
    Home("Trang chủ", Icons.Rounded.Home),
    Devices("Thiết bị", Icons.Rounded.Devices),
    Orders("Đơn thuê", Icons.AutoMirrored.Rounded.Assignment),
    Customers("Khách hàng", Icons.Rounded.People),
    More("Thêm", Icons.Rounded.MoreHoriz)
}

/** Gốc UI dùng chung cho Android và iOS: theme, toast và toàn bộ luồng màn hình. */
@Composable
fun NinoRentRoot() {
    setSingletonImageLoaderFactory { context ->
        ImageLoader.Builder(context)
            .components { add(KtorNetworkFetcherFactory()) }
            .build()
    }
    NinoRentTheme {
        Box(modifier = Modifier.fillMaxSize()) {
            NinoRentApp()
            ToastHost()
        }
    }
}

@Composable
fun NinoRentApp() {
    val context = LocalPlatformContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.openPrefs("ninorent_prefs").also { PendingSync.init(it) } }
    remember { PhotoSync.init(context) }
    val hasCompletedOnboarding = remember { prefs.getBoolean("has_completed_onboarding", false) }
    val hasClearedDemoData = remember { prefs.getBoolean("hasClearedDemoData", false) }
    val activeSession = remember { UserAccountStore.getCurrentSession(context) }
    val isOwner = activeSession == null || activeSession.role == UserRole.OWNER
    var currentScreen by remember {
        mutableStateOf(
            if (activeSession != null) AppScreen.Dashboard
            else if (hasCompletedOnboarding) AppScreen.Login
            else AppScreen.Splash
        )
    }
    var currentTab by remember { mutableStateOf(DashboardTab.Home) }
    var prefilledLoginIdentifier by remember { mutableStateOf("") }

    val isLoggedIn = currentScreen == AppScreen.Dashboard

    // Shared global states across the app
    var isBiometricEnabled by remember { mutableStateOf(true) }
    var lessorInfo by remember { mutableStateOf<LessorInfo>(loadLessorInfoFromPrefs(context)) }
    var bankAccountInfo by remember { mutableStateOf<BankAccountInfo>(loadBankAccountInfoFromPrefs(context)) }

    // Local-first: chỉ lưu xuống máy sau khi đã nạp xong dữ liệu máy của cửa hàng đang đăng nhập.
    var localLoaded by remember { mutableStateOf(false) }
    var localStoreId by remember { mutableStateOf("") }

    var devicesList by remember { mutableStateOf(if (hasClearedDemoData) emptyList() else defaultDevicesList) }
    var ordersList by remember { mutableStateOf(if (hasClearedDemoData) emptyList() else defaultOrdersList) }
    var customersList by remember { mutableStateOf(if (hasClearedDemoData) emptyList() else defaultCustomersList) }
    val createRentalOrderState = remember { CreateRentalOrderState(devicesList) }
    var notificationsList by remember {
        mutableStateOf(
            if (hasClearedDemoData) emptyList()
            else listOf(
                NotificationItem("1", "Cảnh báo đơn thuê quá hạn: #DH004", "DJI Mini 4 Pro Fly More Combo - Công ty Media Pro đã quá hạn 2 ngày!", "10 phút trước", false),
                NotificationItem("2", "Đơn thuê mới #DH005", "Khách hàng Trần Quốc Bảo vừa đặt thuê Canon EOS R6 Mark II.", "1 giờ trước", false),
                NotificationItem("3", "Bảo trì thiết bị", "Fujifilm X-T5 đã đến lịch bảo trì định kỳ.", "2 giờ trước", true)
            )
        )
    }

    var targetDeviceFilter by remember { mutableStateOf<String?>(null) }
    var orderSubScreen by remember { mutableStateOf<String?>(null) }
    var targetOrderFilter by remember { mutableStateOf<String?>(null) }

    var isRefreshingDevices by remember { mutableStateOf(false) }

    val refreshEquipmentFromSupabase = remember {
        { showToast: Boolean ->
            scope.launch(ioDispatcher) {
                isRefreshingDevices = true
                try {
                    val activeSession = UserAccountStore.getCurrentSession(context)
                    val activeStoreId = SupabaseManager.currentStoreId
                        ?: UserAccountStore.activeStoreId.takeIf { it.isNotBlank() }
                        ?: activeSession?.storeId?.takeIf { it.isNotBlank() }
                        ?: "SHOP_0901992349"
                    val fetched = SupabaseManager.fetchEquipment(activeStoreId)
                    if (fetched != null) {
                        val isDemo = !prefs.getBoolean("hasClearedDemoData", false)
                        if (isDemo) {
                            withContext(Dispatchers.Main) { devicesList = fetched }
                        } else {
                            // Local-first: gộp, không để dữ liệu cloud (kể cả rỗng) ghi đè thay đổi trên máy.
                            val (pendingUp, pendingDel) = PendingSync.pendingIds(PendingSync.KIND_EQUIPMENT)
                            val synced = SyncedIds.get(PendingSync.KIND_EQUIPMENT)
                            val merged = mergeLocalFirst(devicesList, fetched, pendingUp, pendingDel, synced) { it.id }
                            SyncedIds.replace(PendingSync.KIND_EQUIPMENT, fetched.map { it.id }.toSet() + (synced intersect pendingUp))
                            withContext(Dispatchers.Main) { devicesList = merged.merged }
                            merged.toPush.forEach { SupabaseManager.insertEquipment(it) }
                        }
                    } else {
                        withContext(Dispatchers.Main) {
                            if (showToast) {
                                showToast(context, "Không thể tải dữ liệu từ Supabase")
                            }
                        }
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        if (showToast) {
                            showToast(context, "Lỗi khi tải dữ liệu: ${e.message}")
                        }
                    }
                } finally {
                    withContext(Dispatchers.Main) {
                        isRefreshingDevices = false
                    }
                }
            }
            Unit
        }
    }

    // Local-first: nạp dữ liệu trên máy trước, rồi đẩy thay đổi đang chờ, rồi mới gộp dữ liệu cloud vào.
    LaunchedEffect(isLoggedIn) {
        if (!isLoggedIn) {
            localLoaded = false
            if (prefs.getBoolean("hasClearedDemoData", false)) {
                // Đăng xuất: không để dữ liệu của cửa hàng này lẫn sang tài khoản đăng nhập sau.
                customersList = emptyList()
                devicesList = emptyList()
                ordersList = emptyList()
            }
            return@LaunchedEffect
        }
        withContext(ioDispatcher) {
            try {
                val activeSession = UserAccountStore.getCurrentSession(context)
                val activeStoreId = SupabaseManager.currentStoreId
                    ?: UserAccountStore.activeStoreId.takeIf { it.isNotBlank() }
                    ?: activeSession?.storeId?.takeIf { it.isNotBlank() }
                    ?: "SHOP_0901992349"

                // 1. Nạp dữ liệu trên máy (hiển thị ngay, không cần mạng)
                val localCusts = LocalDataStore.loadCustomers(prefs, activeStoreId)
                val localEquips = LocalDataStore.loadEquipment(prefs, activeStoreId)
                val localOrders = LocalDataStore.loadOrders(prefs, activeStoreId)
                val hasLocal = localCusts != null || localEquips != null || localOrders != null
                withContext(Dispatchers.Main) {
                    if (hasLocal) {
                        customersList = localCusts ?: emptyList()
                        devicesList = localEquips ?: emptyList()
                        ordersList = localOrders ?: emptyList()
                        prefs.edit().putBoolean("hasClearedDemoData", true).apply()
                    }
                    localStoreId = activeStoreId
                    localLoaded = true
                }

                // 2. Đẩy các thay đổi làm lúc offline lên cloud
                SupabaseManager.flushPending()

                // 3. Lấy dữ liệu cloud và gộp vào dữ liệu máy
                val custsDeferred = async { SupabaseManager.fetchCustomers() }
                val equipsDeferred = async { SupabaseManager.fetchEquipment(activeStoreId) }
                val ordersDeferred = async { SupabaseManager.fetchRentalOrders() }
                val settingsDeferred = async { SupabaseManager.fetchStoreSettings() }

                val remoteCusts = custsDeferred.await()
                val remoteEquips = equipsDeferred.await()
                val remoteOrders = ordersDeferred.await()
                val remoteSettings = settingsDeferred.await()
                // Logo cửa hàng trên cloud (sb:...) → tải về máy nếu máy chưa có
                val remoteLogoLocal = remoteSettings?.lessor_logo_uri
                    ?.takeIf { it.isNotBlank() }
                    ?.let { PhotoSync.toLocalUri(it) }
                    ?.takeIf { !PhotoSync.isRef(it) }

                val cloudUnreachable = remoteCusts == null && remoteEquips == null && remoteOrders == null
                val hasRemoteData = !remoteCusts.isNullOrEmpty() ||
                        !remoteEquips.isNullOrEmpty() ||
                        !remoteOrders.isNullOrEmpty() ||
                        remoteSettings != null

                val isRemoteEmpty = (remoteCusts != null && remoteCusts.isEmpty()) &&
                        (remoteEquips != null && remoteEquips.isEmpty()) &&
                        (remoteOrders != null && remoteOrders.isEmpty()) &&
                        (remoteSettings == null)

                // Chế độ demo (chưa có dữ liệu máy, chưa xóa demo): coi như máy chưa có gì để không đẩy dữ liệu demo lên cloud.
                val (custUp, custDel) = PendingSync.pendingIds(PendingSync.KIND_CUSTOMER)
                val (equipUp, equipDel) = PendingSync.pendingIds(PendingSync.KIND_EQUIPMENT)
                val (orderUp, orderDel) = PendingSync.pendingIds(PendingSync.KIND_ORDER)
                val custSynced = SyncedIds.get(PendingSync.KIND_CUSTOMER)
                val equipSynced = SyncedIds.get(PendingSync.KIND_EQUIPMENT)
                val orderSynced = SyncedIds.get(PendingSync.KIND_ORDER)
                val mergedCusts = mergeLocalFirst(localCusts ?: emptyList(), remoteCusts, custUp, custDel, custSynced) { it.id }
                val mergedEquips = mergeLocalFirst(localEquips ?: emptyList(), remoteEquips, equipUp, equipDel, equipSynced) { it.id }
                val mergedOrders = mergeLocalFirst(localOrders ?: emptyList(), remoteOrders, orderUp, orderDel, orderSynced) { it.id }
                // Cập nhật danh sách id đã đồng bộ = những gì cloud đang có (+ thay đổi đang chờ đẩy của bản ghi từng đồng bộ)
                if (remoteCusts != null) SyncedIds.replace(PendingSync.KIND_CUSTOMER, remoteCusts.map { it.id }.toSet() + (custSynced intersect custUp))
                if (remoteEquips != null) SyncedIds.replace(PendingSync.KIND_EQUIPMENT, remoteEquips.map { it.id }.toSet() + (equipSynced intersect equipUp))
                if (remoteOrders != null) SyncedIds.replace(PendingSync.KIND_ORDER, remoteOrders.map { it.id }.toSet() + (orderSynced intersect orderUp))

                withContext(Dispatchers.Main) {
                    if (hasRemoteData || hasLocal) {
                        if (remoteCusts != null || hasLocal) customersList = mergedCusts.merged
                        if (remoteEquips != null || hasLocal) devicesList = mergedEquips.merged
                        if (remoteOrders != null || hasLocal) ordersList = mergedOrders.merged

                        if (remoteSettings != null) {
                            val newLessorInfo = LessorInfo(
                                name = remoteSettings.lessor_company.ifBlank { defaultLessorInfo.name },
                                address = remoteSettings.lessor_address.ifBlank { defaultLessorInfo.address },
                                representative = remoteSettings.lessor_representative.ifBlank { defaultLessorInfo.representative },
                                phone = remoteSettings.lessor_phone.ifBlank { defaultLessorInfo.phone },
                                // Ưu tiên logo đang có trên máy; máy mới/cài lại thì lấy logo tải từ cloud.
                                logoUri = lessorInfo.logoUri?.takeIf { it.isNotBlank() } ?: remoteLogoLocal
                            )
                            val newBankInfo = BankAccountInfo(
                                bankName = remoteSettings.bank_name.ifBlank { defaultBankAccountInfo.bankName },
                                accountNumber = remoteSettings.bank_account_number.ifBlank { defaultBankAccountInfo.accountNumber },
                                accountHolderName = remoteSettings.bank_account_holder.ifBlank { defaultBankAccountInfo.accountHolderName }
                            )
                            lessorInfo = newLessorInfo
                            saveLessorInfoToPrefs(context, newLessorInfo)

                            bankAccountInfo = newBankInfo
                            saveBankAccountInfoToPrefs(context, newBankInfo)
                        }

                        prefs.edit().putBoolean("hasClearedDemoData", true).apply()
                    } else if (isRemoteEmpty) {
                        val currentlyCleared = prefs.getBoolean("hasClearedDemoData", false)
                        if (!currentlyCleared) {
                            devicesList = defaultDevicesList
                            ordersList = defaultOrdersList
                            customersList = defaultCustomersList
                        } else {
                            devicesList = emptyList()
                            ordersList = emptyList()
                            customersList = emptyList()
                        }
                    }
                    if (cloudUnreachable) {
                        if (AccountAuth.hasSession()) {
                            showToast(context, "Đang offline: dữ liệu được lưu trên máy và sẽ tự đồng bộ khi có mạng")
                        } else {
                            showToast(context, "Cần đăng nhập lại để đồng bộ dữ liệu lên cloud (dữ liệu trên máy vẫn dùng bình thường). Hãy đăng xuất rồi đăng nhập lại.", long = true)
                        }
                    }
                }

                // 3b. Ảnh CCCD chỉ có tham chiếu cloud (vd. sau khi cài lại app): tải về máy, không chặn hiển thị danh sách
                val photoCusts = PhotoSync.resolveCustomers(mergedCusts.merged)
                val photoOrders = PhotoSync.resolveOrders(mergedOrders.merged)
                if (photoCusts.isNotEmpty() || photoOrders.isNotEmpty()) {
                    withContext(Dispatchers.Main) {
                        customersList = PhotoSync.applyCustomers(customersList, photoCusts)
                        ordersList = PhotoSync.applyOrders(ordersList, photoOrders)
                    }
                }

                // 4. Bản ghi chỉ có trên máy: đẩy lên cloud (nếu lỗi sẽ tự vào hàng đợi)
                mergedCusts.toPush.forEach { SupabaseManager.insertCustomer(it) }
                mergedEquips.toPush.forEach { SupabaseManager.insertEquipment(it) }
                mergedOrders.toPush.forEach { SupabaseManager.insertRentalOrder(it) }
            } catch (e: Exception) {
                logError("NinoRentApp", "Cloud pull failed, keeping local data: ${e.message}", e)
            }
        }
    }

    // Tự thử đồng bộ lại các thay đổi đang chờ khi có mạng trở lại.
    LaunchedEffect(isLoggedIn) {
        if (!isLoggedIn) return@LaunchedEffect
        while (true) {
            delay(60_000)
            withContext(ioDispatcher) { SupabaseManager.flushPending() }
        }
    }

    // Lưu dữ liệu xuống máy mỗi khi danh sách thay đổi (chế độ demo thì không lưu).
    LaunchedEffect(devicesList, localLoaded, localStoreId) {
        if (localLoaded && localStoreId.isNotBlank() && prefs.getBoolean("hasClearedDemoData", false)) {
            val snapshot = devicesList
            withContext(ioDispatcher) { LocalDataStore.saveEquipment(prefs, localStoreId, snapshot) }
        }
    }
    LaunchedEffect(ordersList, localLoaded, localStoreId) {
        if (localLoaded && localStoreId.isNotBlank() && prefs.getBoolean("hasClearedDemoData", false)) {
            val snapshot = ordersList
            withContext(ioDispatcher) { LocalDataStore.saveOrders(prefs, localStoreId, snapshot) }
        }
    }
    LaunchedEffect(customersList, localLoaded, localStoreId) {
        if (localLoaded && localStoreId.isNotBlank() && prefs.getBoolean("hasClearedDemoData", false)) {
            val snapshot = customersList
            withContext(ioDispatcher) { LocalDataStore.saveCustomers(prefs, localStoreId, snapshot) }
        }
    }

    // Automatically reconcile equipment status with active rental orders
    LaunchedEffect(devicesList, ordersList) {
        if (devicesList.isNotEmpty()) {
            val reconciled = reconcileEquipmentStatus(devicesList, ordersList)
            if (reconciled != devicesList) {
                val changedDevices = reconciled.filterIndexed { index, eq ->
                    index >= devicesList.size || eq.status != devicesList[index].status
                }
                devicesList = reconciled
                withContext(ioDispatcher) {
                    changedDevices.forEach { eq ->
                        SupabaseManager.updateEquipment(eq)
                    }
                }
            }
        }
    }

    // Automatically check 24h overdue status for active rental orders
    LaunchedEffect(ordersList) {
        val updatedOrders = updateOrdersOverdueStatus24h(ordersList)
        if (updatedOrders != ordersList) {
            val newlyOverdue = updatedOrders.filterIndexed { idx, ord ->
                ord.status == "Quá hạn" && (idx >= ordersList.size || ordersList[idx].status != "Quá hạn")
            }
            ordersList = updatedOrders
            withContext(ioDispatcher) {
                newlyOverdue.forEach { ord ->
                    SupabaseManager.updateRentalOrderStatus(ord.id, "Quá hạn")
                }
            }
        }
    }

    // Cấp mã đơn kế tiếp (không trùng) cho đơn sắp tạo
    LaunchedEffect(ordersList, createRentalOrderState.currentStep, createRentalOrderState.orderSaved) {
        if (!createRentalOrderState.orderSaved && createRentalOrderState.currentStep == 1) {
            createRentalOrderState.generatedOrderId = nextOrderId(ordersList)
        }
    }

    // Thông báo đẩy đơn quá hạn: xin quyền, lưu cửa hàng hiện tại cho tác vụ nền, báo mỗi đơn 1 lần/ngày
    RequestNotificationPermission()
    LaunchedEffect(Unit) { scheduleOverdueChecks(context) }
    LaunchedEffect(ordersList, localLoaded, localStoreId) {
        if (localLoaded && localStoreId.isNotBlank()) {
            val snapshot = ordersList
            withContext(ioDispatcher) {
                prefs.edit().putString(OverdueNotifier.KEY_STORE_ID, localStoreId).apply()
                prefs.edit().putBoolean(NewOrderNotifier.KEY_NOTIFY_ENABLED, isOwner).apply()
                OverdueNotifier.notifyIfNeeded(context, prefs, snapshot)
            }
        }
    }

    // Chủ shop: thỉnh thoảng hỏi cloud xem nhân viên có tạo đơn thuê mới không (khi app đang mở)
    LaunchedEffect(localLoaded, localStoreId, isOwner) {
        if (isOwner && localLoaded && localStoreId.isNotBlank()) {
            while (true) {
                delay(60_000)
                withContext(ioDispatcher) { NewOrderNotifier.check(context, prefs, localStoreId) }
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        when (currentScreen) {
            AppScreen.Splash -> {
                SplashScreen(
                    onNavigateToLogin = {
                        prefs.edit().putBoolean("has_completed_onboarding", true).apply()
                        currentScreen = AppScreen.Login
                    }
                )
            }
            AppScreen.Login -> {
                LoginScreen(
                    prefilledIdentifier = prefilledLoginIdentifier,
                    onLoginSuccess = {
                        currentScreen = AppScreen.Dashboard
                        currentTab = DashboardTab.Home
                    },
                    onNavigateRegister = { currentScreen = AppScreen.Register },
                    onNavigateForgotPassword = { currentScreen = AppScreen.ForgotPassword },
                    isBiometricEnabled = isBiometricEnabled
                )
            }
            AppScreen.Register -> {
                RegisterScreen(
                    onRegisterSuccess = { registeredIdentifier ->
                        prefilledLoginIdentifier = registeredIdentifier
                        currentScreen = AppScreen.Login
                    },
                    onNavigateLogin = { currentScreen = AppScreen.Login }
                )
            }
            AppScreen.ForgotPassword -> {
                ForgotPasswordScreen(
                    onResetPasswordSuccess = { currentScreen = AppScreen.Login },
                    onNavigateLogin = { currentScreen = AppScreen.Login }
                )
            }
            AppScreen.Dashboard -> {
                BackHandler(enabled = currentTab != DashboardTab.Home) {
                    currentTab = DashboardTab.Home
                }
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    bottomBar = {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                            contentColor = PrimaryOrange,
                            tonalElevation = 8.dp
                        ) {
                            DashboardTab.entries.forEach { tab ->
                                NavigationBarItem(
                                    icon = { Icon(tab.icon, contentDescription = tab.title) },
                                    label = {
                                        Text(
                                            text = tab.title,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    selected = currentTab == tab,
                                    onClick = { currentTab = tab },
                                    alwaysShowLabel = true,
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = PrimaryOrange,
                                        selectedTextColor = PrimaryOrange,
                                        indicatorColor = PrimaryOrange.copy(alpha = 0.15f),
                                        unselectedIconColor = Color.Gray,
                                        unselectedTextColor = Color.Gray
                                    )
                                )
                            }
                        }
                    }
                ) { innerPadding ->
                    val innerModifier = Modifier.padding(innerPadding)
                    val handleCreateOrder: (RentalOrder) -> Unit = { incoming ->
                        // Mã đơn trống hoặc trùng đơn đã có → cấp mã mới để không ghi đè đơn cũ
                        val newOrder = if (incoming.id.isBlank() || ordersList.any { it.id == incoming.id }) {
                            incoming.copy(id = nextOrderId(ordersList))
                        } else incoming
                        ordersList = listOf(newOrder) + ordersList
                        NewOrderNotifier.markKnown(prefs, localStoreId, newOrder.id)
                        devicesList = devicesList.map {
                            if (it.name.contains(newOrder.equipmentName.substringBefore("+").trim(), ignoreCase = true)) {
                                val updatedEq = it.copy(status = "Đang thuê")
                                scope.launch(ioDispatcher) { SupabaseManager.updateEquipment(updatedEq) }
                                updatedEq
                            } else it
                        }
                        scope.launch(ioDispatcher) { SupabaseManager.insertRentalOrder(newOrder) }

                        val custName = newOrder.lesseeName.ifBlank { newOrder.customerName }
                        val custPhone = newOrder.lesseePhone
                        if (custName.isNotBlank()) {
                            val existingCust = customersList.find { it.phone == custPhone || it.name.equals(custName, ignoreCase = true) }
                            if (existingCust == null) {
                                val newCust = Customer(
                                    id = randomUuid(),
                                    name = custName,
                                    phone = custPhone,
                                    address = newOrder.lesseeAddress,
                                    idNumber = newOrder.lesseeIdNumber,
                                    idIssueDate = newOrder.lesseeIdIssueDate,
                                    idCardFrontPhotoUri = newOrder.idCardFrontPhotoUri,
                                    idCardBackPhotoUri = newOrder.idCardBackPhotoUri,
                                    storeId = SupabaseManager.currentStoreId ?: ""
                                )
                                customersList = listOf(newCust) + customersList
                                scope.launch(ioDispatcher) { SupabaseManager.insertCustomer(newCust) }
                            } else {
                                // Update existing customer if photos are added
                                if (existingCust.idCardFrontPhotoUri != newOrder.idCardFrontPhotoUri || existingCust.idCardBackPhotoUri != newOrder.idCardBackPhotoUri) {
                                    val updatedCust = existingCust.copy(
                                        idCardFrontPhotoUri = newOrder.idCardFrontPhotoUri ?: existingCust.idCardFrontPhotoUri,
                                        idCardBackPhotoUri = newOrder.idCardBackPhotoUri ?: existingCust.idCardBackPhotoUri
                                    )
                                    customersList = customersList.map { if (it.id == updatedCust.id) updatedCust else it }
                                    scope.launch(ioDispatcher) { SupabaseManager.insertCustomer(updatedCust) }
                                }
                            }
                        }
                    }

                    when (currentTab) {
                        DashboardTab.Home -> DashboardScreen(
                            devicesList = devicesList,
                            ordersList = ordersList,
                            notificationsList = notificationsList,
                            customersList = customersList,
                            onNotificationRead = { notifId ->
                                notificationsList = notificationsList.map {
                                    if (it.id == notifId) it.copy(isRead = true) else it
                                }
                            },
                            onMarkAllNotificationsRead = {
                                notificationsList = notificationsList.map { it.copy(isRead = true) }
                            },
                            onStatClick = { statType ->
                                when (statType) {
                                    "Đang thuê" -> {
                                        targetOrderFilter = "Đang thuê"
                                        currentTab = DashboardTab.Orders
                                    }
                                    "Sẵn sàng" -> {
                                        targetDeviceFilter = "Sẵn sàng"
                                        currentTab = DashboardTab.Devices
                                    }
                                    "Tạm ngưng" -> {
                                        targetDeviceFilter = "Tạm ngưng"
                                        currentTab = DashboardTab.Devices
                                    }
                                    "Quá hạn" -> {
                                        targetOrderFilter = "Quá hạn"
                                        currentTab = DashboardTab.Orders
                                    }
                                }
                            },
                            onNavigateToTab = { tab -> currentTab = tab },
                            onCreateOrder = handleCreateOrder,
                            modifier = innerModifier
                        )
                        DashboardTab.Devices -> DeviceListScreen(
                            devicesList = devicesList,
                            ordersList = ordersList,
                            customersList = customersList,
                            onAddEquipment = { newEquip ->
                                devicesList = listOf(newEquip) + devicesList
                                scope.launch(ioDispatcher) { SupabaseManager.insertEquipment(newEquip) }
                            },
                            onEditEquipment = { updatedEquip ->
                                devicesList = devicesList.map { if (it.id == updatedEquip.id) updatedEquip else it }
                                scope.launch(ioDispatcher) { SupabaseManager.updateEquipment(updatedEquip) }
                            },
                            onDeleteEquipment = { deletedEquip ->
                                devicesList = devicesList.filter { it.id != deletedEquip.id }
                                scope.launch(ioDispatcher) { SupabaseManager.deleteEquipment(deletedEquip.id) }
                            },
                            onCreateOrder = handleCreateOrder,
                            onRefreshEquipment = { refreshEquipmentFromSupabase(true) },
                            isRefreshing = isRefreshingDevices,
                            initialFilter = targetDeviceFilter,
                            onFilterConsumed = { targetDeviceFilter = null },
                            modifier = innerModifier
                        )
                        DashboardTab.Orders -> RentalOrdersScreen(
                            ordersList = ordersList,
                            devicesList = devicesList,
                            customersList = customersList,
                            lessorInfo = lessorInfo,
                            createRentalOrderState = createRentalOrderState,
                            externalSelectedSubScreen = orderSubScreen,
                            onExternalSubScreenChange = { orderSubScreen = it },
                            isAdmin = isOwner,
                            onClearDemoData = {
                                devicesList = emptyList()
                                ordersList = emptyList()
                                customersList = emptyList()
                                notificationsList = emptyList()
                                prefs.edit().putBoolean("hasClearedDemoData", true).apply()
                            },
                            onCreateOrder = handleCreateOrder,
                            onUpdateOrder = { updatedOrder ->
                                val oldOrder = ordersList.find { it.id == updatedOrder.id }
                                ordersList = ordersList.map { if (it.id == updatedOrder.id) updatedOrder else it }
                                if (oldOrder != null && oldOrder.status != updatedOrder.status) {
                                    val newEquipmentStatus = when (updatedOrder.status) {
                                        "Đã trả" -> "Sẵn sàng"
                                        else -> "Đang thuê"
                                    }
                                    devicesList = devicesList.map {
                                        if (it.name.contains(updatedOrder.equipmentName.substringBefore("+").trim(), ignoreCase = true)) {
                                            val updatedEq = it.copy(status = newEquipmentStatus)
                                            scope.launch(ioDispatcher) { SupabaseManager.updateEquipment(updatedEq) }
                                            updatedEq
                                        } else it
                                    }
                                }
                                scope.launch(ioDispatcher) { SupabaseManager.insertRentalOrder(updatedOrder) }
                                showToast(context, "Cập nhật đơn thành công")
                            },
                            onDeleteOrder = { orderToDelete ->
                                ordersList = ordersList.filter { it.id != orderToDelete.id }
                                devicesList = devicesList.map {
                                    if (it.name.contains(orderToDelete.equipmentName.substringBefore("+").trim(), ignoreCase = true)) {
                                        val updatedEq = it.copy(status = "Sẵn sàng")
                                        scope.launch(ioDispatcher) { SupabaseManager.updateEquipment(updatedEq) }
                                        updatedEq
                                    } else it
                                }
                                scope.launch(ioDispatcher) { SupabaseManager.deleteRentalOrder(orderToDelete.id) }
                                showToast(context, "Đã xóa đơn thuê thành công")
                            },
                            onPayOrder = { orderId ->
                                val paidOrder = ordersList.find { it.id == orderId }
                                ordersList = ordersList.map {
                                    if (it.id == orderId) it.copy(status = "Đã trả") else it
                                }
                                if (paidOrder != null) {
                                    devicesList = devicesList.map {
                                        if (it.name.contains(paidOrder.equipmentName.substringBefore("+").trim(), ignoreCase = true)) {
                                            val updatedEq = it.copy(status = "Sẵn sàng")
                                            scope.launch(ioDispatcher) { SupabaseManager.updateEquipment(updatedEq) }
                                            updatedEq
                                        } else it
                                    }
                                }
                                scope.launch(ioDispatcher) { SupabaseManager.updateRentalOrderStatus(orderId, "Đã trả") }
                            },
                            initialFilter = targetOrderFilter,
                            onFilterConsumed = { targetOrderFilter = null },
                            modifier = innerModifier
                        )
                        DashboardTab.Customers -> CustomersScreen(
                            customerList = customersList,
                            onAddCustomer = { newCust ->
                                customersList = listOf(newCust) + customersList
                                scope.launch(ioDispatcher) { SupabaseManager.insertCustomer(newCust) }
                            },
                            onUpdateCustomer = { updated ->
                                customersList = customersList.map { if (it.id == updated.id) updated else it }
                                scope.launch(ioDispatcher) { SupabaseManager.insertCustomer(updated) }
                            },
                            onDeleteCustomer = { custToDelete ->
                                customersList = customersList.filter { it.id != custToDelete.id }
                                scope.launch(ioDispatcher) { SupabaseManager.deleteCustomer(custToDelete.id) }
                            },
                            modifier = innerModifier
                        )
                        DashboardTab.More -> MoreScreen(
                            staffAccounts = UserAccountStore.getRegisteredAccounts(context),
                            customers = customersList,
                            equipment = devicesList,
                            rentalOrders = ordersList,
                            onLogout = {
                                UserAccountStore.setCurrentSession(context, null)
                                currentScreen = AppScreen.Login
                            },
                            isBiometricEnabled = isBiometricEnabled,
                            onBiometricToggle = { isBiometricEnabled = it },
                            lessorInfo = lessorInfo,
                            onUpdateLessorInfo = { updated ->
                                lessorInfo = updated
                                saveLessorInfoToPrefs(context, updated)
                            },
                            bankAccountInfo = bankAccountInfo,
                            onUpdateBankAccountInfo = { updated ->
                                bankAccountInfo = updated
                                saveBankAccountInfoToPrefs(context, updated)
                            },
                            onClearDemoData = {
                                devicesList = emptyList()
                                ordersList = emptyList()
                                customersList = emptyList()
                                notificationsList = emptyList()
                            },
                            modifier = innerModifier
                        )
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
fun NinoRentAppPreview() {
    NinoRentTheme {
        NinoRentApp()
    }
}
