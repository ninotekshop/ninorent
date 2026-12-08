package com.ninotek.ninorent.ui.dashboard

import com.ninotek.ninorent.platform.LocalPlatformContext
import com.ninotek.ninorent.platform.rememberPhoneDialer
import com.ninotek.ninorent.platform.showToast
import com.ninotek.ninorent.platform.rememberCameraCapture
import com.ninotek.ninorent.platform.rememberGalleryPicker
import com.ninotek.ninorent.platform.randomUuid
import com.ninotek.ninorent.platform.currentTimeMillis
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import org.jetbrains.compose.ui.tooling.preview.Preview
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ninotek.ninorent.model.Customer
import com.ninotek.ninorent.ui.theme.NinoRentTheme
import com.ninotek.ninorent.ui.theme.PrimaryOrange

val defaultCustomersList = listOf(
    Customer("1", "Nguyễn Văn Nam", "090 123 4567", "123 Lê Lợi, TP. Quy Nhơn, Gia Lai", "Cá nhân", "nam.nguyen@example.com", "012345678901"),
    Customer("2", "Lê Thị Mai", "098 765 4321", "45 Nguyễn Trãi, TP. Quy Nhơn, Bình Định", "Cá nhân", "mai.le@example.com", "052200001234"),
    Customer("3", "Công ty TNHH ABC", "024 3838 9999", "Tòa Keangnam, Nam Từ Liêm, Hà Nội", "Công ty", "contact@abc.vn", "0101234567"),
    Customer("4", "Hoàng Minh Tuấn", "090 987 6543", "12 Hai Bà Trưng, Hoàn Kiếm, Hà Nội", "Cá nhân", "tuan.hoang@example.com", "034098765432"),
    Customer("5", "Công ty Truyền thông Media Pro", "028 3939 8888", "Quận 1, TP. Hồ Chí Minh", "Công ty", "info@mediapro.vn", "0309876543"),
    Customer("6", "Trần Quốc Bảo", "091 222 3344", "78 Láng Hạ, Đống Đa, Hà Nội", "Cá nhân", "bao.tran@example.com", "001091222334")
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomersScreen(
    customerList: List<Customer> = defaultCustomersList,
    onAddCustomer: (Customer) -> Unit = {},
    onDeleteCustomer: (Customer) -> Unit = {},
    onUpdateCustomer: (Customer) -> Unit = {},
    modifier: Modifier = Modifier
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("Tất cả") }
    var showAddDialog by remember { mutableStateOf(false) }
    var editingCustomer by remember { mutableStateOf<Customer?>(null) }
    var selectedCustomer by remember { mutableStateOf<Customer?>(null) }
    var showDetailDialog by remember { mutableStateOf(false) }
    var customerToDelete by remember { mutableStateOf<Customer?>(null) }
    var showDeleteConfirmDialog by remember { mutableStateOf(false) }

    val individualCount = customerList.count { it.type == "Cá nhân" }
    val companyCount = customerList.count { it.type == "Công ty" }
    val totalCount = customerList.size

    val filterPills = listOf("Tất cả ($totalCount)", "Cá nhân ($individualCount)", "Công ty ($companyCount)")

    val filteredCustomers = customerList.filter { customer ->
        val matchesSearch = customer.name.contains(searchQuery, ignoreCase = true) ||
                customer.phone.contains(searchQuery, ignoreCase = true) ||
                customer.address.contains(searchQuery, ignoreCase = true) ||
                customer.idNumber.contains(searchQuery, ignoreCase = true)
        val matchesFilter = when (selectedFilter) {
            "Cá nhân" -> customer.type == "Cá nhân"
            "Công ty" -> customer.type == "Công ty"
            else -> true
        }
        matchesSearch && matchesFilter
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text("Khách hàng", fontWeight = FontWeight.Bold, fontSize = 20.sp) },
                actions = {
                    IconButton(onClick = { showAddDialog = true }) {
                        Icon(Icons.Rounded.PersonAdd, contentDescription = "Thêm khách hàng", tint = PrimaryOrange)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAddDialog = true },
                containerColor = PrimaryOrange,
                contentColor = Color.White,
                shape = CircleShape
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Thêm khách hàng")
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Search Bar
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Tìm kiếm khách hàng (Tên, SĐT, CCCD)...") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = Color.Gray) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Xóa")
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = PrimaryOrange,
                    unfocusedBorderColor = Color.LightGray,
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface
                )
            )

            // Filter Pills
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                filterPills.forEach { pill ->
                    val pillName = pill.substringBefore(" (")
                    val isSelected = selectedFilter == pillName || (selectedFilter == "Tất cả" && pill.startsWith("Tất cả"))
                    FilterChip(
                        selected = isSelected,
                        onClick = {
                            selectedFilter = if (pillName == "Tất cả") "Tất cả" else pillName
                        },
                        label = { Text(pill, fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = PrimaryOrange.copy(alpha = 0.15f),
                            selectedLabelColor = PrimaryOrange
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // Customer List
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 80.dp, top = 4.dp)
            ) {
                items(filteredCustomers) { customer ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                selectedCustomer = customer
                                showDetailDialog = true
                            },
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .padding(16.dp)
                                .fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(50.dp)
                                    .clip(CircleShape)
                                    .background(PrimaryOrange.copy(alpha = 0.15f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (customer.type == "Công ty") Icons.Rounded.Business else Icons.Rounded.Person,
                                    contentDescription = null,
                                    tint = PrimaryOrange,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = customer.name,
                                        fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f)
                                    )
                                    val isCompany = customer.type == "Công ty"
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (isCompany) Color(0xFFE3F2FD) else Color(0xFFFFF3E0)
                                    ) {
                                        Text(
                                            text = customer.type,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isCompany) Color(0xFF1565C0) else Color(0xFFEF6C00)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Icon(Icons.Rounded.Phone, contentDescription = null, tint = Color.Gray, modifier = Modifier.size(14.dp))
                                    Text(
                                        text = customer.phone,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = PrimaryOrange,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Icon(Icons.Rounded.LocationOn, contentDescription = null, tint = Color.Gray, modifier = Modifier.size(14.dp))
                                    Text(
                                        text = customer.address,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.Gray,
                                        maxLines = 1
                                    )
                                }
                            }
                            IconButton(
                                onClick = { editingCustomer = customer }
                            ) {
                                Icon(
                                    Icons.Rounded.Edit,
                                    contentDescription = "Sửa thông tin khách hàng",
                                    tint = PrimaryOrange
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Add Customer Dialog ("Thêm khách hàng")
    if (showAddDialog || editingCustomer != null) {
        val editing = editingCustomer
        var name by remember(editing?.id) { mutableStateOf(editing?.name ?: "") }
        var phone by remember(editing?.id) { mutableStateOf(editing?.phone ?: "") }
        var address by remember(editing?.id) { mutableStateOf(editing?.address ?: "") }
        var type by remember(editing?.id) { mutableStateOf(editing?.type ?: "Cá nhân") }
        var email by remember(editing?.id) { mutableStateOf(editing?.email ?: "") }
        var idNumber by remember(editing?.id) { mutableStateOf(editing?.idNumber ?: "") }
        var showQrScannerDialog by remember { mutableStateOf(false) }

        var frontPhotoUri by remember(editing?.id) { mutableStateOf<String?>(editing?.idCardFrontPhotoUri) }
        var frontPhotoBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
        var backPhotoUri by remember(editing?.id) { mutableStateOf<String?>(editing?.idCardBackPhotoUri) }
        var backPhotoBitmap by remember { mutableStateOf<ImageBitmap?>(null) }

        val context = LocalPlatformContext.current
        val hapticFeedback = LocalHapticFeedback.current

        val frontPhotoLauncher = rememberGalleryPicker("cust_front_gal") { photo ->
            frontPhotoUri = photo.uri
            frontPhotoBitmap = null
        }
        val frontCameraLauncher = rememberCameraCapture("cust_front_cam") { photo ->
            frontPhotoBitmap = photo.preview
            frontPhotoUri = photo.uri
        }
        val backPhotoLauncher = rememberGalleryPicker("cust_back_gal") { photo ->
            backPhotoUri = photo.uri
            backPhotoBitmap = null
        }
        val backCameraLauncher = rememberCameraCapture("cust_back_cam") { photo ->
            backPhotoBitmap = photo.preview
            backPhotoUri = photo.uri
        }

        AlertDialog(
            onDismissRequest = { showAddDialog = false; editingCustomer = null },
            title = { Text(if (editing != null) "Sửa thông tin khách hàng" else "Thêm khách hàng mới", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Loại khách hàng:", fontWeight = FontWeight.Medium, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = type == "Cá nhân",
                            onClick = { type = "Cá nhân" },
                            label = { Text("Cá nhân") }
                        )
                        FilterChip(
                            selected = type == "Công ty",
                            onClick = { type = "Công ty" },
                            label = { Text("Công ty") }
                        )
                    }

                    if (type == "Cá nhân") {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = PrimaryOrange.copy(alpha = 0.08f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, tint = PrimaryOrange)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Quét nhanh CCCD từ QR Code", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                        Text("Tự động điền Họ tên, Số CCCD, Địa chỉ", fontSize = 10.sp, color = Color.Gray)
                                    }
                                }

                                Spacer(modifier = Modifier.width(6.dp))

                                Button(
                                    onClick = { showQrScannerDialog = true },
                                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryOrange),
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Icon(Icons.Rounded.CameraAlt, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Quét", fontWeight = FontWeight.Bold, fontSize = 11.sp, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Tên khách hàng / Công ty *") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = phone,
                        onValueChange = { phone = it },
                        label = { Text("Số điện thoại *") },
                        singleLine = true,
                        maxLines = 1,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = idNumber,
                        onValueChange = { idNumber = it },
                        label = { Text(if (type == "Công ty") "Mã số thuế" else "Số CCCD / GPLX") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = address,
                        onValueChange = { address = it },
                        label = { Text("Địa chỉ") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = email,
                        onValueChange = { email = it },
                        label = { Text("Email") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (type == "Cá nhân") {
                        Text("Ảnh chụp giấy tờ tùy thân:", fontWeight = FontWeight.Medium, fontSize = 13.sp)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            IdCardPhotoPickerBox(
                                title = "Mặt trước",
                                photoUri = frontPhotoUri,
                                photoBitmap = frontPhotoBitmap,
                                onPickPhotoFromGallery = { frontPhotoLauncher() },
                                onTakePhotoFromCamera = { frontCameraLauncher() },
                                onRetakePhoto = { frontCameraLauncher() },
                                onClearPhoto = {
                                    frontPhotoUri = null
                                    frontPhotoBitmap = null
                                },
                                modifier = Modifier.weight(1f)
                            )

                            IdCardPhotoPickerBox(
                                title = "Mặt sau",
                                photoUri = backPhotoUri,
                                photoBitmap = backPhotoBitmap,
                                onPickPhotoFromGallery = { backPhotoLauncher() },
                                onTakePhotoFromCamera = { backCameraLauncher() },
                                onRetakePhoto = { backCameraLauncher() },
                                onClearPhoto = {
                                    backPhotoUri = null
                                    backPhotoBitmap = null
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (name.isNotBlank() && phone.isNotBlank()) {
                            val newCust = Customer(
                                id = randomUuid(),
                                name = name,
                                phone = phone,
                                address = address.ifBlank { "TP. Quy Nhơn, Bình Định" },
                                type = type,
                                email = email.ifBlank { "contact@example.com" },
                                idNumber = idNumber.ifBlank { "012345678901" },
                                idCardFrontPhotoUri = frontPhotoUri,
                                idCardBackPhotoUri = backPhotoUri
                            )
                            if (editing != null) {
                                onUpdateCustomer(
                                    editing.copy(
                                        name = name,
                                        phone = phone,
                                        address = address.ifBlank { editing.address },
                                        type = type,
                                        email = email.ifBlank { editing.email },
                                        idNumber = idNumber.ifBlank { editing.idNumber },
                                        idCardFrontPhotoUri = frontPhotoUri,
                                        idCardBackPhotoUri = backPhotoUri
                                    )
                                )
                            } else {
                                onAddCustomer(newCust)
                            }
                            showAddDialog = false
                            editingCustomer = null
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryOrange)
                ) {
                    Text(if (editing != null) "Lưu thay đổi" else "Lưu khách hàng")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false; editingCustomer = null }) {
                    Text("Hủy")
                }
            }
        )

        if (showQrScannerDialog) {
            CccdCameraScannerSheet(
                onDismiss = { showQrScannerDialog = false },
                onCccdScanned = { cccdData ->
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                    name = cccdData.fullName
                    idNumber = cccdData.cccdNumber
                    address = cccdData.address
                    showToast(context, "Đã quét mã QR CCCD thành công!")
                    showQrScannerDialog = false
                }
            )
        }
    }

    // Customer Detail Dialog
    if (showDetailDialog && selectedCustomer != null) {
        val cust = selectedCustomer!!
        val dialPhone = rememberPhoneDialer(onError = { showToast(null, "Không mở được trình quay số") })
        AlertDialog(
            onDismissRequest = { showDetailDialog = false },
            icon = { Icon(Icons.Rounded.Person, contentDescription = null, tint = PrimaryOrange, modifier = Modifier.size(36.dp)) },
            title = { Text(cust.name, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Phân loại: ${cust.type}", fontWeight = FontWeight.Medium)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = cust.phone.isNotBlank()) { dialPhone(cust.phone) }
                            .padding(vertical = 4.dp)
                    ) {
                        Icon(Icons.Rounded.Phone, contentDescription = "Gọi điện", tint = PrimaryOrange, modifier = Modifier.size(18.dp))
                        Text(
                            "Số điện thoại: ${cust.phone}",
                            color = PrimaryOrange,
                            fontWeight = FontWeight.Bold,
                            textDecoration = TextDecoration.Underline
                        )
                    }
                    if (cust.idNumber.isNotBlank()) {
                        Text("CCCD/Mã số thuế: ${cust.idNumber}", fontWeight = FontWeight.Medium)
                    }
                    Text("Địa chỉ: ${cust.address}")
                    Text("Email: ${cust.email}")

                    if (!cust.idCardFrontPhotoUri.isNullOrEmpty() || !cust.idCardBackPhotoUri.isNullOrEmpty()) {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        Text("Ảnh giấy tờ tùy thân:", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (!cust.idCardFrontPhotoUri.isNullOrEmpty()) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    PhotoImage(
                                        model = cust.idCardFrontPhotoUri,
                                        contentDescription = "Mặt trước",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(70.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .border(1.dp, Color.LightGray, RoundedCornerShape(8.dp))
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text("Mặt trước", fontSize = 10.sp, color = Color.Gray)
                                }
                            }
                            if (!cust.idCardBackPhotoUri.isNullOrEmpty()) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    PhotoImage(
                                        model = cust.idCardBackPhotoUri,
                                        contentDescription = "Mặt sau",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(70.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .border(1.dp, Color.LightGray, RoundedCornerShape(8.dp))
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text("Mặt sau", fontSize = 10.sp, color = Color.Gray)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { showDetailDialog = false },
                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryOrange)
                ) {
                    Text("Đóng")
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = {
                        showDetailDialog = false
                        customerToDelete = cust
                        showDeleteConfirmDialog = true
                    },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.Red),
                    border = BorderStroke(1.dp, Color.Red),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Xóa khách hàng", fontSize = 12.sp)
                }
            }
        )
    }

    // Customer Delete Confirmation Dialog
    if (showDeleteConfirmDialog && customerToDelete != null) {
        val target = customerToDelete!!
        AlertDialog(
            onDismissRequest = { showDeleteConfirmDialog = false },
            title = { Text("Xóa khách hàng", fontWeight = FontWeight.Bold) },
            text = { Text("Bạn có chắc chắn muốn xóa khách hàng '${target.name}' không?") },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteCustomer(target)
                        showDeleteConfirmDialog = false
                        customerToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Xóa", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirmDialog = false }) {
                    Text("Hủy")
                }
            }
        )
    }
}

@Preview(showBackground = true)
@Composable
fun CustomersScreenPreview() {
    NinoRentTheme {
        CustomersScreen()
    }
}
