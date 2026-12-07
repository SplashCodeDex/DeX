package com.dexstudios.dex.network

import androidx.compose.runtime.mutableStateSetOf
import com.dexstudios.dex.core.network.PairRequestInfo
import kotlinx.coroutines.flow.MutableStateFlow

object AuthState {
    val pairedFingerprints = mutableStateSetOf<String>()
    val pairedTokens = mutableMapOf<String, String>()
    val pairedTimes = mutableMapOf<String, Long>()
    val pairedAliases = mutableMapOf<String, String>()
    val incomingPairRequest = MutableStateFlow<PairRequestInfo?>(null)
}
