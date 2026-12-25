package com.lanlink.di

import android.content.Context
import com.lanlink.data.local.db.LanLinkDatabase
import com.lanlink.data.local.prefs.IdentityDataStore
import com.lanlink.data.repository.CallLogRepository
import com.lanlink.data.repository.ChatRepository
import com.lanlink.data.repository.IdentityTrustRepository
import com.lanlink.data.repository.LocalCallLogRepository
import com.lanlink.data.repository.LocalChatRepository
import com.lanlink.data.repository.LocalIdentityTrustRepository
import com.lanlink.data.repository.LocalTransferRepository
import com.lanlink.data.repository.TransferRepository
import com.lanlink.data.storage.LanFileStorage
import com.lanlink.data.storage.ScopedStorageManager
import com.lanlink.network.call.CallAudioRouteManager
import com.lanlink.network.call.LanWebRtcCallEngine
import com.lanlink.network.control.ControlChannelEngine
import com.lanlink.network.discovery.LanDiscoveryEngine
import com.lanlink.network.discovery.WifiNetworkMonitor
import com.lanlink.network.media.CircularVideoNoteEngine
import com.lanlink.network.media.VoiceNoteEngine
import com.lanlink.network.transfer.FileTransferEngine
import com.lanlink.service.LanLinkSessionCoordinator
import com.lanlink.service.LanNotificationManager
import com.lanlink.ui.viewmodel.CallViewModel
import com.lanlink.ui.viewmodel.ChatViewModel
import com.lanlink.ui.viewmodel.NearbyViewModel
import com.lanlink.ui.viewmodel.OnboardingViewModel
import com.lanlink.ui.viewmodel.SettingsViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Pure-Kotlin dependency container wiring all 100% offline LanLink subsystems.
 */
class LanLinkContainer(context: Context) {
    private val appContext = context.applicationContext
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // Data Layer
    val database: LanLinkDatabase = LanLinkDatabase.create(appContext)
    val identityDataStore = IdentityDataStore(appContext)
    val fileStorage: LanFileStorage = ScopedStorageManager(appContext)
    val notificationManager = LanNotificationManager(appContext)

    val identityTrustRepository: IdentityTrustRepository =
        LocalIdentityTrustRepository(identityDataStore, database.peerDao())
    val chatRepository: ChatRepository =
        LocalChatRepository(database.messageDao())
    val transferRepository: TransferRepository =
        LocalTransferRepository(database.fileTransferDao())
    val callLogRepository: CallLogRepository =
        LocalCallLogRepository(database.callLogDao())

    // Network & Media Engines
    val wifiNetworkMonitor = WifiNetworkMonitor(appContext)
    val controlChannelEngine = ControlChannelEngine(
        identityTrustRepository = identityTrustRepository,
        chatRepository = chatRepository,
        externalScope = applicationScope
    )
    val fileTransferEngine = FileTransferEngine(
        identityTrustRepository = identityTrustRepository,
        chatRepository = chatRepository,
        transferRepository = transferRepository,
        fileStorage = fileStorage,
        controlChannel = controlChannelEngine,
        externalScope = applicationScope
    )
    val discoveryEngine = LanDiscoveryEngine(
        context = appContext,
        identityTrustRepository = identityTrustRepository,
        externalScope = applicationScope
    )
    val voiceNoteEngine = VoiceNoteEngine(
        context = appContext,
        fileStorage = fileStorage,
        fileTransferEngine = fileTransferEngine,
        externalScope = applicationScope
    )
    val circularVideoNoteEngine = CircularVideoNoteEngine(
        context = appContext,
        fileStorage = fileStorage,
        fileTransferEngine = fileTransferEngine,
        externalScope = applicationScope
    )
    val audioRouteManager = CallAudioRouteManager(appContext)
    val callEngine = LanWebRtcCallEngine(
        context = appContext,
        identityTrustRepository = identityTrustRepository,
        callLogRepository = callLogRepository,
        controlChannel = controlChannelEngine,
        audioRouteManager = audioRouteManager,
        externalScope = applicationScope
    )

    // Orchestrator
    val sessionCoordinator = LanLinkSessionCoordinator(
        identityTrustRepository = identityTrustRepository,
        wifiNetworkMonitor = wifiNetworkMonitor,
        discoveryEngine = discoveryEngine,
        controlChannelEngine = controlChannelEngine,
        fileTransferEngine = fileTransferEngine,
        callEngine = callEngine,
        externalScope = applicationScope
    )

    // ViewModel Factories
    fun createOnboardingViewModel() = OnboardingViewModel(
        identityTrustRepository = identityTrustRepository,
        fileStorage = fileStorage,
        sessionCoordinator = sessionCoordinator
    )

    fun createNearbyViewModel() = NearbyViewModel(
        identityTrustRepository = identityTrustRepository,
        chatRepository = chatRepository,
        sessionCoordinator = sessionCoordinator
    )

    fun createChatViewModel(peerDeviceId: String) = ChatViewModel(
        peerDeviceId = peerDeviceId,
        identityTrustRepository = identityTrustRepository,
        chatRepository = chatRepository,
        transferRepository = transferRepository,
        fileStorage = fileStorage,
        controlChannel = controlChannelEngine,
        fileTransferEngine = fileTransferEngine,
        voiceNoteEngine = voiceNoteEngine,
        circularVideoNoteEngine = circularVideoNoteEngine,
        sessionCoordinator = sessionCoordinator
    )

    fun createCallViewModel() = CallViewModel(
        callEngine = callEngine,
        callLogRepository = callLogRepository,
        identityTrustRepository = identityTrustRepository
    )

    fun createSettingsViewModel() = SettingsViewModel(
        identityTrustRepository = identityTrustRepository,
        callLogRepository = callLogRepository,
        fileStorage = fileStorage,
        sessionCoordinator = sessionCoordinator
    )
}
