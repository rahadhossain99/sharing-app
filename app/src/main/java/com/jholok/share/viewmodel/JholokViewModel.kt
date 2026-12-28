package com.jholok.share.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jholok.share.audio.SoundFeedbackManager
import com.jholok.share.data.PrefsStore
import com.jholok.share.engine.JholokTransferEngine
import com.jholok.share.media.MediaRepository
import com.jholok.share.model.AppTab
import com.jholok.share.model.ConnectionState
import com.jholok.share.model.DeviceStorageSummary
import com.jholok.share.model.EngineSnapshot
import com.jholok.share.model.FileCategory
import com.jholok.share.model.FileSortOrder
import com.jholok.share.model.NearbyPeer
import com.jholok.share.model.PickableFile
import com.jholok.share.model.QrPayload
import com.jholok.share.model.TransferItem
import com.jholok.share.model.UserPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class JholokViewModel(application: Application) : AndroidViewModel(application) {

    private val prefsStore = PrefsStore(application)
    private val mediaRepository = MediaRepository(application)

    val soundFeedback = SoundFeedbackManager(
        context = application,
        enabledProvider = { prefsStore.state.value.soundEffectsEnabled },
        volumeProvider = { prefsStore.state.value.soundVolume }
    )

    private val transferEngine = JholokTransferEngine(
        context = application,
        onConnectedSound = { soundFeedback.playConnectChime() },
        onTransferCompleteSound = { soundFeedback.playTransferCompleteChord() },
        onIncomingRequestSound = { soundFeedback.playScanBeep() }
    )

    val engineState: StateFlow<EngineSnapshot> = transferEngine.state
    val prefs: StateFlow<UserPrefs> = prefsStore.state

    private val _selectedTab = MutableStateFlow(AppTab.CONNECT)
    val selectedTab: StateFlow<AppTab> = _selectedTab.asStateFlow()

    private val _selectedCategory = MutableStateFlow(FileCategory.PHOTOS)
    val selectedCategory: StateFlow<FileCategory> = _selectedCategory.asStateFlow()

    private val _fileSortOrder = MutableStateFlow(FileSortOrder.NEWEST)
    val fileSortOrder: StateFlow<FileSortOrder> = _fileSortOrder.asStateFlow()

    private val _categoryFiles = MutableStateFlow<List<PickableFile>>(emptyList())
    val categoryFiles: StateFlow<List<PickableFile>> = _categoryFiles.asStateFlow()

    private val _isLoadingFiles = MutableStateFlow(false)
    val isLoadingFiles: StateFlow<Boolean> = _isLoadingFiles.asStateFlow()

    private val _selectedFiles = MutableStateFlow<Map<String, PickableFile>>(emptyMap())
    val selectedFiles: StateFlow<Map<String, PickableFile>> = _selectedFiles.asStateFlow()

    private val _storageSummary = MutableStateFlow(DeviceStorageSummary())
    val storageSummary: StateFlow<DeviceStorageSummary> = _storageSummary.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private var loadFilesJob: Job? = null

    init {
        val p = prefs.value
        transferEngine.setLocalDeviceId(prefsStore.getOrCreateDeviceId())
        transferEngine.setAutoSaveToGallery(p.autoSaveToGallery)
        transferEngine.setChunkSizeBytes(p.chunkSizeBytes)
        transferEngine.updateDeviceName(p.deviceName)
        refreshFiles()
        refreshStorage()
    }

    fun selectTab(tab: AppTab) {
        _selectedTab.value = tab
        if (tab == AppTab.FILES && _categoryFiles.value.isEmpty()) refreshFiles()
        if (tab == AppTab.SETTINGS) refreshStorage()
    }

    fun selectCategory(category: FileCategory) {
        _selectedCategory.value = category
        refreshFiles()
    }

    fun setFileSortOrder(order: FileSortOrder) {
        _fileSortOrder.value = order
        refreshFiles()
    }

    fun refreshFiles() {
        val cat = _selectedCategory.value
        val sort = _fileSortOrder.value
        val includeSys = prefs.value.includeSystemApps
        loadFilesJob?.cancel()
        val job = viewModelScope.launch {
            _isLoadingFiles.value = true
            try {
                _categoryFiles.value = mediaRepository.loadCategory(cat, sort, includeSys)
            } finally {
                if (loadFilesJob === coroutineContext[Job]) {
                    _isLoadingFiles.value = false
                }
            }
        }
        loadFilesJob = job
    }

    fun refreshStorage() {
        viewModelScope.launch {
            _storageSummary.value = mediaRepository.computeStorageSummary()
        }
    }

    fun toggleFileSelection(file: PickableFile) {
        _selectedFiles.update { current ->
            val mutable = current.toMutableMap()
            if (mutable.containsKey(file.id)) mutable.remove(file.id) else mutable[file.id] = file
            mutable
        }
    }

    fun selectAllVisible(files: List<PickableFile>) {
        _selectedFiles.update { current ->
            val mutable = current.toMutableMap()
            files.forEach { mutable[it.id] = it }
            mutable
        }
    }

    fun clearSelection() {
        _selectedFiles.value = emptyMap()
    }

    fun addSystemPickedUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val app = getApplication<Application>()
        viewModelScope.launch {
            val resolved = withContext(Dispatchers.IO) {
                uris.forEach { uri ->
                    runCatching {
                        app.contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    }
                }
                mediaRepository.resolvePickedUris(uris)
            }
            if (resolved.isEmpty()) return@launch
            _selectedFiles.update { current ->
                val mutable = current.toMutableMap()
                resolved.forEach { mutable[it.id] = it }
                mutable
            }
            if (engineState.value.connectionState == ConnectionState.CONNECTED) {
                sendSelectedFiles()
            } else {
                _toastMessage.value = "${resolved.size}টি ফাইল বাছাই হয়েছে। কানেক্ট করে পাঠান।"
            }
        }
    }

    fun ensureRadarActive() {
        transferEngine.ensureRadarActive(prefs.value.deviceName)
    }

    fun refreshRadar() {
        transferEngine.startPureRadar(prefs.value.deviceName)
    }

    fun cancelConnect() {
        transferEngine.cancelOutgoingConnect(prefs.value.deviceName)
        _toastMessage.value = "কানেকশন অনুরোধ বাতিল করা হয়েছে"
    }

    fun openDeviceGallery() {
        val app = getApplication<Application>()
        val candidates = listOf(
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
            Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
        for (intent in candidates) {
            val opened = runCatching {
                app.startActivity(intent)
                true
            }.getOrDefault(false)
            if (opened) return
        }
        _toastMessage.value = "গ্যালারি অ্যাপ পাওয়া যায়নি"
    }

    fun startHosting(useHotspot: Boolean = prefs.value.preferHotspotOffline) {
        transferEngine.startHosting(prefs.value.deviceName, useHotspot)
    }

    fun onQrScanned(payload: QrPayload) {
        soundFeedback.playScanBeep()
        _toastMessage.value = "${payload.deviceName}-এর সাথে কানেক্ট হচ্ছে…"
        transferEngine.connectToPeer(payload, prefs.value.deviceName)
    }

    fun connectToNearbyPeer(peer: NearbyPeer) {
        soundFeedback.playTapTick()
        _toastMessage.value = "${peer.deviceName}-এর সাথে রাডার কানেক্ট হচ্ছে…"
        transferEngine.connectToNearbyPeer(peer, prefs.value.deviceName)
    }

    fun sendSelectedFiles() {
        val files = _selectedFiles.value.values.toList()
        if (files.isEmpty()) {
            _toastMessage.value = "পাঠানোর জন্য অন্তত একটি ফাইল বাছাই করুন"
            return
        }
        if (engineState.value.connectionState != ConnectionState.CONNECTED) {
            _toastMessage.value = "আগে রাডার দিয়ে অন্য ফোনের সাথে কানেক্ট করুন"
            _selectedTab.value = AppTab.CONNECT
            return
        }
        transferEngine.sendFiles(files)
        _selectedFiles.value = emptyMap()
        _selectedTab.value = AppTab.TRANSFERS
        _toastMessage.value = "${files.size}টি ফাইল বিদ্যুতের গতিতে পাঠানো শুরু হয়েছে"
    }

    /**
     * One-tap Re-Share for any received/sent file in the Vault!
     * If connected to a peer, blasts it directly over Jholok.
     * Otherwise opens Android's native Share Sheet so the user can still share immediately.
     */
    fun reshareVaultItems(items: List<TransferItem>) {
        if (items.isEmpty()) return
        viewModelScope.launch {
            val pickables = withContext(Dispatchers.IO) {
                items.mapNotNull { transferEngine.vault.toPickableFile(it) }
            }
            if (pickables.isEmpty()) {
                _toastMessage.value = "এই ফাইলটি আর ডিভাইসে পাওয়া যাচ্ছে না"
                return@launch
            }

            if (engineState.value.connectionState == ConnectionState.CONNECTED) {
                transferEngine.sendFiles(pickables)
                _toastMessage.value = "${pickables.size}টি ফাইল আবার পাঠানো শুরু হয়েছে"
            } else {
                shareViaAndroidSheet(pickables)
            }
        }
    }

    private fun shareViaAndroidSheet(files: List<PickableFile>) {
        val app = getApplication<Application>()
        try {
            val intent = if (files.size == 1) {
                val f = files.first()
                Intent(Intent.ACTION_SEND).apply {
                    type = f.mimeType.ifBlank { "*/*" }
                    putExtra(Intent.EXTRA_STREAM, f.uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            } else {
                val uris = ArrayList(files.map { it.uri })
                Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = "*/*"
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
            val chooser = Intent.createChooser(intent, "ফাইল শেয়ার করুন").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            app.startActivity(chooser)
        } catch (_: Exception) {
            _toastMessage.value = "শেয়ার শিট খোলা যায়নি। অন্য ফোন কানেক্ট করে পাঠান।"
        }
    }

    fun removeVaultItem(itemId: String, deleteFromDevice: Boolean) {
        transferEngine.removeVaultRecord(itemId, deleteFromDevice)
        _toastMessage.value = if (deleteFromDevice) {
            "ফাইলটি ডিভাইস ও তালিকা থেকে মুছে ফেলা হয়েছে"
        } else {
            "তালিকা থেকে সরানো হয়েছে"
        }
        refreshStorage()
    }

    fun removeVaultItems(itemIds: Set<String>, deleteFromDevice: Boolean) {
        if (itemIds.isEmpty()) return
        transferEngine.removeVaultRecords(itemIds, deleteFromDevice)
        _toastMessage.value = "${itemIds.size}টি আইটেম মুছে ফেলা হয়েছে"
        refreshStorage()
    }

    fun cancelTransfer(transferId: String) {
        transferEngine.cancelTransfer(transferId)
        _toastMessage.value = "ট্রান্সফার বাতিল করা হয়েছে"
    }

    fun sendTextDrop(text: String) {
        if (engineState.value.connectionState != ConnectionState.CONNECTED) {
            _toastMessage.value = "টেক্সট পাঠাতে আগে অন্য ফোনের সাথে কানেক্ট করুন"
            return
        }
        transferEngine.sendTextDrop(text)
        soundFeedback.playTapTick()
        _toastMessage.value = "টেক্সট পাঠানো হয়েছে"
    }

    fun acceptIncomingConnection() {
        soundFeedback.playTapTick()
        transferEngine.acceptIncomingConnection()
    }

    fun rejectIncomingConnection() {
        transferEngine.rejectIncomingConnection()
        _toastMessage.value = "কানেকশন অনুরোধ বাতিল করা হয়েছে"
    }

    fun disconnect() {
        transferEngine.disconnectAndRestartRadar(prefs.value.deviceName)
        _toastMessage.value = "সংযোগ বিচ্ছিন্ন করা হয়েছে"
    }

    fun updatePrefs(transform: (UserPrefs) -> UserPrefs) {
        val prev = prefs.value
        prefsStore.update(transform)
        val next = prefs.value
        if (prev.deviceName != next.deviceName) transferEngine.updateDeviceName(next.deviceName)
        if (prev.autoSaveToGallery != next.autoSaveToGallery) transferEngine.setAutoSaveToGallery(next.autoSaveToGallery)
        if (prev.chunkSizeBytes != next.chunkSizeBytes) transferEngine.setChunkSizeBytes(next.chunkSizeBytes)
        if (prev.includeSystemApps != next.includeSystemApps && _selectedCategory.value == FileCategory.APPS) {
            refreshFiles()
        }
        if (prev.preferHotspotOffline != next.preferHotspotOffline &&
            engineState.value.connectionState != ConnectionState.CONNECTED
        ) {
            startHosting(next.preferHotspotOffline)
        }
    }

    fun clearHistory(deleteFiles: Boolean = false) {
        transferEngine.clearHistory(deleteFiles)
        _toastMessage.value = "ট্রান্সফার ইতিহাস মুছে ফেলা হয়েছে"
        refreshStorage()
    }

    fun consumeToast() {
        _toastMessage.value = null
    }

    fun openReceivedFile(uri: Uri, mimeType: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mimeType.ifBlank { "*/*" })
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            getApplication<Application>().startActivity(intent)
        } catch (_: Exception) {
            _toastMessage.value = "ফাইলটি খোলার উপযুক্ত অ্যাপ পাওয়া যায়নি"
        }
    }

    override fun onCleared() {
        loadFilesJob?.cancel()
        transferEngine.release()
        soundFeedback.release()
        super.onCleared()
    }
}
