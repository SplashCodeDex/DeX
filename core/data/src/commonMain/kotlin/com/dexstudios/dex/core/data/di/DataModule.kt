package com.dexstudios.dex.core.data.di

import com.dexstudios.dex.core.data.BatteryAlertPrefsStore
import com.dexstudios.dex.core.data.ClipboardHistoryDataStore
import com.dexstudios.dex.core.data.DataStoreEntitlementStorage
import com.dexstudios.dex.core.data.DataStoreOfflineQueueStorage
import com.dexstudios.dex.core.data.DataStorePhotoBackupIndexStorage
import com.dexstudios.dex.core.data.HandoffHistoryStore
import com.dexstudios.dex.core.data.NotificationPrefsStore
import org.koin.dsl.module

/**
 * Koin module binding all persistence primitives in `:core:data`.
 * Requires a `DataStore<Preferences>` singleton in the host Koin graph.
 */
val dataModule = module {
    single { DataStoreEntitlementStorage(dataStore = get()) }
    single { DataStoreOfflineQueueStorage(dataStore = get()) }
    single { ClipboardHistoryDataStore(dataStore = get(), accelerator = getOrNull()) }
    single { DataStorePhotoBackupIndexStorage(dataStore = get()) }
    single { HandoffHistoryStore(dataStore = get()) }
    single { NotificationPrefsStore(dataStore = get()) }
    single { BatteryAlertPrefsStore(dataStore = get()) }
}
