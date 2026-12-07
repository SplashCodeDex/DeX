package com.dexstudios.dex.ui.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class ProfileExpansionStage { Collapsed, NamePill, FullIsland }

enum class NavPillExpansionStage {
    IconOnly,
    IconAndLabel,
    FullTabs,
}

/**
 * State holder for the top Dynamic Island (plan 044).
 */
object TopIslandState {
    var profileStage by mutableStateOf(ProfileExpansionStage.Collapsed)
    var navPillStage by mutableStateOf(NavPillExpansionStage.FullTabs)
    var isOnboardingVisible by mutableStateOf(false)

    val isAnyProfileExpanded: Boolean
        get() = profileStage != ProfileExpansionStage.Collapsed

    var isProfileExpanded: Boolean
        get() = profileStage == ProfileExpansionStage.FullIsland
        set(value) {
            profileStage = if (value) ProfileExpansionStage.FullIsland else ProfileExpansionStage.Collapsed
        }

    fun advanceProfileStage() {
        profileStage = when (profileStage) {
            ProfileExpansionStage.Collapsed -> ProfileExpansionStage.NamePill
            ProfileExpansionStage.NamePill -> ProfileExpansionStage.FullIsland
            ProfileExpansionStage.FullIsland -> ProfileExpansionStage.Collapsed
        }
    }

    fun collapseProfile() {
        profileStage = ProfileExpansionStage.Collapsed
    }

    fun collapseNavPillToLabel() {
        navPillStage = NavPillExpansionStage.IconAndLabel
    }

    fun collapseNavPillToIcon() {
        navPillStage = NavPillExpansionStage.IconOnly
    }

    fun expandNavPill() {
        navPillStage = NavPillExpansionStage.FullTabs
    }
}
