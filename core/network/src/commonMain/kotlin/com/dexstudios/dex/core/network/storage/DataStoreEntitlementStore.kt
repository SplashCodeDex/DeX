package com.dexstudios.dex.core.network.storage

import com.dexstudios.dex.core.data.DataStoreEntitlementStorage
import com.dexstudios.dex.core.data.StoredEntitlementRecord
import com.dexstudios.dex.core.domain.entitlement.EntitlementSnapshot
import com.dexstudios.dex.core.domain.entitlement.EntitlementStore
import com.dexstudios.dex.core.domain.entitlement.EntitlementTier
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Domain [EntitlementStore] adapter backed by [DataStoreEntitlementStorage] in `:core:data`.
 * Persists Free/Pro tier + license metadata across desktop and Android restarts.
 */
class DataStoreEntitlementStore(private val storage: DataStoreEntitlementStorage) : EntitlementStore {
    private val _entitlement = MutableStateFlow(storage.state.value.toDomain())
    override val entitlement: StateFlow<EntitlementSnapshot> = _entitlement.asStateFlow()

    /** Hydrates persisted entitlement state from DataStore into [entitlement]. */
    suspend fun hydrate(): EntitlementSnapshot {
        val loaded = storage.hydrate().toDomain()
        _entitlement.value = loaded
        return loaded
    }

    override suspend fun update(snapshot: EntitlementSnapshot) {
        storage.save(snapshot.toStored())
        _entitlement.value = snapshot
    }

    /** Convenience helper to switch tier while preserving optional license metadata. */
    suspend fun setTier(tier: EntitlementTier, licenseId: String? = _entitlement.value.licenseId, verifiedAtMillis: Long? = _entitlement.value.verifiedAtMillis) {
        update(
            EntitlementSnapshot(
                tier = tier,
                licenseId = if (tier == EntitlementTier.PRO) licenseId else null,
                verifiedAtMillis = if (tier == EntitlementTier.PRO) verifiedAtMillis else null,
            ),
        )
    }

    suspend fun clear() {
        storage.clear()
        _entitlement.value = EntitlementSnapshot()
    }

    private fun StoredEntitlementRecord.toDomain(): EntitlementSnapshot = EntitlementSnapshot(
        tier = if (tier.equals(StoredEntitlementRecord.TIER_PRO, ignoreCase = true)) {
            EntitlementTier.PRO
        } else {
            EntitlementTier.FREE
        },
        licenseId = licenseId,
        verifiedAtMillis = verifiedAtMillis,
    )

    private fun EntitlementSnapshot.toStored(): StoredEntitlementRecord = StoredEntitlementRecord(
        tier = if (tier == EntitlementTier.PRO) StoredEntitlementRecord.TIER_PRO else StoredEntitlementRecord.TIER_FREE,
        licenseId = licenseId,
        verifiedAtMillis = verifiedAtMillis,
    )
}
