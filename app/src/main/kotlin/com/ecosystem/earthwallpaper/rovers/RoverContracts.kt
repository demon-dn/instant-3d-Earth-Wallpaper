package com.ecosystem.earthwallpaper.rovers

import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class RoverStatus {
    ACTIVE,
    INACTIVE,
}

enum class RoverKind {
    ROVER,
    HELICOPTER,
}

data class RoverEntry(
    val id: String,
    val nameRu: String,
    val nameEn: String,
    val latDeg: Float,
    val lonEastDeg: Float,
    val status: RoverStatus,
    val lastContactDateIso: String?,
    val agency: String,
    val missionName: String? = null,
    val kind: RoverKind = RoverKind.ROVER,
)

sealed interface RoverSyncStatus {
    data object Disabled : RoverSyncStatus
    data object Syncing : RoverSyncStatus
    data class Cached(val updatedEpochMillis: Long) : RoverSyncStatus
    data class FallbackOffline(val reason: String) : RoverSyncStatus
}

interface RoverStateSource {
    val statusFlow: StateFlow<RoverSyncStatus>
    fun currentRovers(): List<RoverEntry>
    fun onConfigUpdated(config: WallpaperConfig)
    fun onEngineVisibilityChanged(engineTag: String, visible: Boolean)
    fun requestManualRefresh()
}

object NoOpRoverStateSource : RoverStateSource {
    override val statusFlow: StateFlow<RoverSyncStatus> =
        MutableStateFlow(RoverSyncStatus.Disabled)

    override fun currentRovers(): List<RoverEntry> = emptyList()
    override fun onConfigUpdated(config: WallpaperConfig) = Unit
    override fun onEngineVisibilityChanged(engineTag: String, visible: Boolean) = Unit
    override fun requestManualRefresh() = Unit
}
