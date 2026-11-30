package com.ninotek.ninorent

import com.ninotek.ninorent.model.CartItem
import com.ninotek.ninorent.model.Customer
import com.ninotek.ninorent.model.Equipment
import com.ninotek.ninorent.model.RentalOrder
import com.ninotek.ninorent.platform.Prefs
import com.ninotek.ninorent.platform.PrefsEditor
import com.ninotek.ninorent.utils.LocalDataStore
import com.ninotek.ninorent.utils.PendingSync
import com.ninotek.ninorent.utils.mergeLocalFirst
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakePrefs : Prefs {
    val map = mutableMapOf<String, Any?>()
    override fun getString(key: String, default: String?) = map[key] as? String ?: default
    override fun getBoolean(key: String, default: Boolean) = map[key] as? Boolean ?: default
    override fun contains(key: String) = map.containsKey(key)
    override fun edit(): PrefsEditor = object : PrefsEditor {
        override fun putString(key: String, value: String?) = apply { map[key] = value }
        override fun putBoolean(key: String, value: Boolean) = apply { map[key] = value }
        override fun remove(key: String) = apply { map.remove(key) }
        override fun apply() {}
    }
}

class LocalFirstTest {

    private fun ids(list: List<String>) = list.sorted()

    @Test
    fun merge_remoteNull_keepsLocal() {
        val r = mergeLocalFirst(listOf("a", "b"), null, emptySet(), emptySet()) { it }
        assertEquals(listOf("a", "b"), r.merged)
        assertTrue(r.toPush.isEmpty())
    }

    @Test
    fun merge_remoteEmpty_neverWipesLocal_andPushesLocalOnly() {
        val r = mergeLocalFirst(listOf("a", "b"), emptyList(), emptySet(), emptySet()) { it }
        assertEquals(listOf("a", "b"), r.merged)
        assertEquals(listOf("a", "b"), r.toPush)
    }

    @Test
    fun merge_pendingUpsert_localWinsOverRemote() {
        data class Item(val id: String, val v: Int)
        val r = mergeLocalFirst(
            local = listOf(Item("1", 2)),
            remote = listOf(Item("1", 1), Item("2", 9)),
            pendingUpsertIds = setOf("1"),
            pendingDeleteIds = emptySet()
        ) { it.id }
        assertEquals(listOf(Item("1", 2), Item("2", 9)), r.merged)
        assertTrue(r.toPush.isEmpty())
    }

    @Test
    fun merge_notPending_remoteWins() {
        data class Item(val id: String, val v: Int)
        val r = mergeLocalFirst(listOf(Item("1", 2)), listOf(Item("1", 5)), emptySet(), emptySet()) { it.id }
        assertEquals(listOf(Item("1", 5)), r.merged)
    }

    @Test
    fun merge_pendingDelete_removesFromBothSides() {
        val r = mergeLocalFirst(listOf("a", "b"), listOf("b", "c"), emptySet(), setOf("b")) { it }
        assertEquals(listOf("c", "a"), r.merged)
    }

    @Test
    fun merge_syncedButMissingOnCloud_isTreatedAsDeletedElsewhere() {
        // "a" từng đồng bộ rồi cloud không còn -> đã xóa ở thiết bị khác; "b" chưa từng đồng bộ -> giữ và đẩy lên
        val r = mergeLocalFirst(listOf("a", "b"), listOf("c"), emptySet(), emptySet(), setOf("a")) { it }
        assertEquals(listOf("c", "b"), r.merged)
        assertEquals(listOf("b"), r.toPush)
    }

    @Test
    fun merge_syncedButPendingUpsert_isKept() {
        val r = mergeLocalFirst(listOf("a"), emptyList(), setOf("a"), emptySet(), setOf("a")) { it }
        assertEquals(listOf("a"), r.merged)
        assertTrue(r.toPush.isEmpty())
    }

    @Test
    fun syncedIds_markUnmarkReplace() = runTest {
        com.ninotek.ninorent.utils.SyncedIds.init(FakePrefs())
        com.ninotek.ninorent.utils.SyncedIds.replace("customer", emptySet())
        com.ninotek.ninorent.utils.SyncedIds.mark("customer", "c1")
        com.ninotek.ninorent.utils.SyncedIds.mark("customer", "c2")
        com.ninotek.ninorent.utils.SyncedIds.unmark("customer", "c1")
        assertEquals(setOf("c2"), com.ninotek.ninorent.utils.SyncedIds.get("customer"))
        com.ninotek.ninorent.utils.SyncedIds.replace("customer", setOf("x"))
        assertEquals(setOf("x"), com.ninotek.ninorent.utils.SyncedIds.get("customer"))
    }

    @Test
    fun localStore_roundTrip_isLossless() {
        val prefs = FakePrefs()
        val cust = Customer(id = "c1", name = "An", phone = "090", address = "QN", idCardFrontPhotoUri = "file:///x.jpg", storeId = "SHOP_1")
        val equip = Equipment(id = "e1", name = "Canon R6", category = "Máy ảnh", categorySubtitle = "Máy ảnh - Canon",
            pricePerDay = "200.000", status = "Sẵn sàng", icon = Icons.Rounded.CameraAlt, serialNumber = "SN1", storeId = "SHOP_1")
        val order = RentalOrder(id = "o1", equipmentName = "Canon R6", dateRange = "01/12 - 03/12", price = "600.000",
            status = "Đang thuê", customerName = "An", equipmentItems = listOf(CartItem("i1", "Canon R6", "200.000", "SN1")),
            lesseePhone = "090", storeId = "SHOP_1")

        LocalDataStore.saveCustomers(prefs, "SHOP_1", listOf(cust))
        LocalDataStore.saveEquipment(prefs, "SHOP_1", listOf(equip))
        LocalDataStore.saveOrders(prefs, "SHOP_1", listOf(order))

        assertEquals(listOf(cust), LocalDataStore.loadCustomers(prefs, "SHOP_1"))
        assertEquals("200.000", LocalDataStore.loadEquipment(prefs, "SHOP_1")!!.single().pricePerDay)
        assertEquals(listOf(order), LocalDataStore.loadOrders(prefs, "SHOP_1"))
        // Dữ liệu của cửa hàng khác không lẫn vào
        assertEquals(null, LocalDataStore.loadCustomers(prefs, "SHOP_2"))
    }

    @Test
    fun pendingQueue_coalescesAndFlushesInOrder() = runTest {
        PendingSync.init(FakePrefs())
        PendingSync.clearAll()
        PendingSync.enqueueUpsert(PendingSync.KIND_CUSTOMER, "c1", "{\"v\":1}")
        PendingSync.enqueueUpsert(PendingSync.KIND_CUSTOMER, "c1", "{\"v\":2}") // thay bản cũ
        PendingSync.enqueueStatus("o1", "Đã trả")
        PendingSync.enqueueDelete(PendingSync.KIND_EQUIPMENT, "e1")
        assertEquals(3, PendingSync.count())

        val (up, del) = PendingSync.pendingIds(PendingSync.KIND_CUSTOMER)
        assertEquals(setOf("c1"), up)
        assertTrue(del.isEmpty())

        // Mất mạng ở thay đổi thứ 2: thay đổi 1 được gỡ, 2 và 3 còn lại, đúng thứ tự
        var calls = 0
        val remaining = PendingSync.flush { calls++; calls < 2 }
        assertEquals(2, calls)
        assertEquals(2, remaining)

        // Có mạng lại: đẩy hết
        assertEquals(0, PendingSync.flush { true })
    }

    @Test
    fun pendingQueue_deleteDropsEarlierOpsOfSameRecord() = runTest {
        PendingSync.init(FakePrefs())
        PendingSync.clearAll()
        PendingSync.enqueueUpsert(PendingSync.KIND_ORDER, "o1", "{}")
        PendingSync.enqueueStatus("o1", "Quá hạn")
        PendingSync.enqueueDelete(PendingSync.KIND_ORDER, "o1")
        assertEquals(1, PendingSync.count())
        assertEquals(setOf("o1"), PendingSync.pendingIds(PendingSync.KIND_ORDER).second)
    }
}
