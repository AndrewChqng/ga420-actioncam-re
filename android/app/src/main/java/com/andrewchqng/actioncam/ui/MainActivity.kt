package com.andrewchqng.actioncam.ui

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.LruCache
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.andrewchqng.actioncam.R
import com.andrewchqng.actioncam.net.WifiNetworkHelper
import com.andrewchqng.actioncam.ptp.PropCategory
import com.andrewchqng.actioncam.ptp.PropertyCatalog
import com.andrewchqng.actioncam.ptp.PtpCodec
import com.andrewchqng.actioncam.ptp.PtpDataType
import com.andrewchqng.actioncam.ptp.PtpForm
import com.andrewchqng.actioncam.ptp.PtpIpClient
import com.andrewchqng.actioncam.ptp.PtpObjectInfo
import com.andrewchqng.actioncam.ptp.PtpPropDesc
import com.andrewchqng.actioncam.ptp.PtpStorageInfo
import com.andrewchqng.actioncam.ptp.PtpValue
import com.andrewchqng.actioncam.rtsp.RtspH264Player
import com.google.android.material.switchmaterial.SwitchMaterial
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private enum class ActiveTab { SETTINGS, FILES }
    private enum class FileFilter { ALL, VIDEOS, PHOTOS }

    private val executor = Executors.newSingleThreadExecutor()
    private val thumbCache = object : LruCache<Long, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: Long, value: Bitmap): Int = value.byteCount
    }

    private var client: PtpIpClient? = null
    private var rtspPlayer: RtspH264Player? = null
    private var previewRequested: Boolean = false
    private var surfaceReady: Boolean = false
    private var pendingPermAction: (() -> Unit)? = null
    private var activeTab: ActiveTab = ActiveTab.SETTINGS
    private var fileFilter: FileFilter = FileFilter.ALL

    private var loadedProps: List<PtpPropDesc> = emptyList()
    private var loadedFiles: List<PtpObjectInfo> = emptyList()
    private var storages: List<PtpStorageInfo> = emptyList()
    private var lastSyncSummary: String? = null
    private var boundToWifi: Boolean = false
    @Volatile private var thumbEpoch: Int = 0

    private lateinit var statusText: TextView
    private lateinit var hostInput: EditText
    private lateinit var portInput: EditText
    private lateinit var connectBtn: Button
    private lateinit var previewBtn: Button
    private lateinit var refreshBtn: Button
    private lateinit var syncTimeBtn: Button
    private lateinit var previewContainer: FrameLayout
    private lateinit var previewSurface: SurfaceView
    private lateinit var previewStatusText: TextView
    private lateinit var tabSettingsBtn: Button
    private lateinit var tabFilesBtn: Button
    private lateinit var settingsPanel: View
    private lateinit var filesPanel: View
    private lateinit var autoSyncSwitch: SwitchMaterial
    private lateinit var showVendorSwitch: SwitchMaterial
    private lateinit var searchInput: EditText
    private lateinit var progressBar: ProgressBar
    private lateinit var propsContainer: LinearLayout
    private lateinit var filesSummaryText: TextView
    private lateinit var downloadProgress: ProgressBar
    private lateinit var filesContainer: LinearLayout
    private lateinit var filterAllBtn: Button
    private lateinit var filterVideosBtn: Button
    private lateinit var filterPhotosBtn: Button

    private val prefs by lazy { getSharedPreferences("actioncam_prefs", Context.MODE_PRIVATE) }

    private val localNetPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val action = pendingPermAction
        pendingPermAction = null
        if (granted) {
            action?.invoke()
        } else {
            statusText.text = "Local network permission denied — required on Android 17+ to reach 192.168.1.1"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        hostInput = findViewById(R.id.hostInput)
        portInput = findViewById(R.id.portInput)
        connectBtn = findViewById(R.id.connectBtn)
        previewBtn = findViewById(R.id.previewBtn)
        refreshBtn = findViewById(R.id.refreshBtn)
        syncTimeBtn = findViewById(R.id.syncTimeBtn)
        previewContainer = findViewById(R.id.previewContainer)
        previewSurface = findViewById(R.id.previewSurface)
        previewStatusText = findViewById(R.id.previewStatusText)
        tabSettingsBtn = findViewById(R.id.tabSettingsBtn)
        tabFilesBtn = findViewById(R.id.tabFilesBtn)
        settingsPanel = findViewById(R.id.settingsPanel)
        filesPanel = findViewById(R.id.filesPanel)
        autoSyncSwitch = findViewById(R.id.autoSyncSwitch)
        showVendorSwitch = findViewById(R.id.showVendorSwitch)
        searchInput = findViewById(R.id.searchInput)
        progressBar = findViewById(R.id.progressBar)
        propsContainer = findViewById(R.id.propsContainer)
        filesSummaryText = findViewById(R.id.filesSummaryText)
        downloadProgress = findViewById(R.id.downloadProgress)
        filesContainer = findViewById(R.id.filesContainer)
        filterAllBtn = findViewById(R.id.filterAllBtn)
        filterVideosBtn = findViewById(R.id.filterVideosBtn)
        filterPhotosBtn = findViewById(R.id.filterPhotosBtn)

        hostInput.setText(prefs.getString("host", getString(R.string.default_host)))
        portInput.setText(prefs.getInt("port", 15740).toString())
        autoSyncSwitch.isChecked = prefs.getBoolean("auto_sync", true)
        showVendorSwitch.isChecked = prefs.getBoolean("show_vendor", true)

        connectBtn.setOnClickListener {
            if (client?.isConnected == true) disconnect() else connectAndLoad()
        }
        previewBtn.setOnClickListener { togglePreview() }
        refreshBtn.setOnClickListener {
            if (activeTab == ActiveTab.FILES) refreshFiles() else refreshAllProps()
        }
        syncTimeBtn.setOnClickListener { syncTimeNow() }

        tabSettingsBtn.setOnClickListener { switchTab(ActiveTab.SETTINGS) }
        tabFilesBtn.setOnClickListener { switchTab(ActiveTab.FILES) }

        filterAllBtn.setOnClickListener { fileFilter = FileFilter.ALL; renderFiles() }
        filterVideosBtn.setOnClickListener { fileFilter = FileFilter.VIDEOS; renderFiles() }
        filterPhotosBtn.setOnClickListener { fileFilter = FileFilter.PHOTOS; renderFiles() }

        previewSurface.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                surfaceReady = true
                if (previewRequested) startRtspStream()
            }
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
            override fun surfaceDestroyed(holder: SurfaceHolder) {
                surfaceReady = false
                stopRtspStream()
            }
        })

        autoSyncSwitch.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("auto_sync", checked).apply()
        }
        showVendorSwitch.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("show_vendor", checked).apply()
            renderProps()
        }
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = renderProps()
        })
    }

    override fun onPause() {
        super.onPause()
        if (previewRequested) stopRtspStream()
    }

    override fun onResume() {
        super.onResume()
        if (previewRequested && surfaceReady && rtspPlayer == null) startRtspStream()
    }

    override fun onDestroy() {
        super.onDestroy()
        thumbEpoch++
        stopRtspStream()
        val existing = client
        client = null
        executor.execute { runCatching { existing?.close() } }
        executor.shutdown()
    }

    private fun switchTab(tab: ActiveTab) {
        activeTab = tab
        val isSettings = tab == ActiveTab.SETTINGS
        settingsPanel.visibility = if (isSettings) View.VISIBLE else View.GONE
        filesPanel.visibility = if (isSettings) View.GONE else View.VISIBLE
        tabSettingsBtn.alpha = if (isSettings) 1f else 0.55f
        tabFilesBtn.alpha = if (isSettings) 0.55f else 1f
        if (!isSettings && client?.isConnected == true) {
            refreshFiles()
        } else if (isSettings) {
            thumbEpoch++
        }
    }

    private fun ensureLocalNetworkPermission(action: () -> Unit) {
        if (Build.VERSION.SDK_INT >= 37) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_LOCAL_NETWORK,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                pendingPermAction = action
                localNetPermissionLauncher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
                return
            }
        }
        action()
    }

    private fun togglePreview() {
        if (previewRequested) {
            previewRequested = false
            stopRtspStream()
            previewContainer.visibility = View.GONE
            previewBtn.text = "Preview"
        } else {
            ensureLocalNetworkPermission {
                previewRequested = true
                previewContainer.visibility = View.VISIBLE
                previewBtn.text = "Hide"
                previewStatusText.text = "Starting preview..."
                if (surfaceReady) startRtspStream()
            }
        }
    }

    private fun startRtspStream() {
        stopRtspStream()
        val host = hostInput.text.toString().trim().ifEmpty { "192.168.1.1" }
        val url = "rtsp://$host:554/H264?W=640&H=360&FPS=30&BR=5000000"
        val (factory, _) = WifiNetworkHelper.getWifiSocketFactory(this)
        val player = RtspH264Player(
            socketFactory = factory,
            url = url,
            surface = previewSurface.holder.surface,
            onStatus = { msg -> runOnUiThread { previewStatusText.text = msg } },
        )
        rtspPlayer = player
        player.start()
    }

    private fun stopRtspStream() {
        rtspPlayer?.stop()
        rtspPlayer = null
    }

    private fun setBusy(busy: Boolean) {
        progressBar.visibility = if (busy) View.VISIBLE else View.GONE
        connectBtn.isEnabled = !busy
        val connected = client?.isConnected == true
        refreshBtn.isEnabled = !busy && connected
        syncTimeBtn.isEnabled = !busy && connected
    }

    private fun connectAndLoad() {
        ensureLocalNetworkPermission { connectAndLoadInternal() }
    }

    private fun connectAndLoadInternal() {
        val host = hostInput.text.toString().trim().ifEmpty { "192.168.1.1" }
        val port = portInput.text.toString().trim().toIntOrNull() ?: 15740
        val shouldAutoSync = autoSyncSwitch.isChecked
        prefs.edit().putString("host", host).putInt("port", port).apply()

        setBusy(true)
        statusText.text = "Connecting to $host:$port..."

        executor.execute {
            runCatching {
                client?.close()
                val (factory, isWifi) = WifiNetworkHelper.getWifiSocketFactory(this)
                boundToWifi = isWifi
                val ptp = PtpIpClient(socketFactory = factory)
                val deviceInfo = ptp.connect(host, port)
                client = ptp

                var syncNote: String? = null
                if (shouldAutoSync && deviceInfo.props.contains(PropertyCatalog.PROP_CAMERA_DATE)) {
                    val before = ptp.getDevicePropDesc(PropertyCatalog.PROP_CAMERA_DATE)
                    if (before.writable && before.dataType == PtpDataType.STRING) {
                        val (syncRc, target) = ptp.syncClock()
                        syncNote = if (syncRc == PtpCodec.RC_OK) {
                            "Clock synced: ${before.currentValue?.rawDisplay() ?: "?"} → $target"
                        } else {
                            "Clock sync failed (0x%04x)".format(syncRc)
                        }
                    }
                }

                val st = ptp.getStorageInfos()
                val descs = deviceInfo.props.map { code -> ptp.getDevicePropDesc(code) }
                Triple(deviceInfo, st, descs to syncNote)
            }.onSuccess { (deviceInfo, st, pair) ->
                val (descs, syncNote) = pair
                runOnUiThread {
                    storages = st
                    loadedProps = descs
                    lastSyncSummary = syncNote
                    connectBtn.text = getString(R.string.disconnect)
                    updateStatusHeader(deviceInfo.props.size)
                    renderProps()
                    setBusy(false)
                    if (syncNote != null) {
                        Toast.makeText(this, syncNote, Toast.LENGTH_LONG).show()
                    }
                    if (activeTab == ActiveTab.FILES) {
                        refreshFiles()
                    }
                }
            }.onFailure { err ->
                runCatching { client?.close() }
                client = null
                runOnUiThread {
                    connectBtn.text = getString(R.string.connect)
                    statusText.text = "Connect failed: ${err.message}"
                    setBusy(false)
                }
            }
        }
    }

    private fun disconnect() {
        thumbEpoch++
        setBusy(true)
        val existing = client
        client = null
        executor.execute {
            runCatching { existing?.close() }
            runOnUiThread {
                loadedProps = emptyList()
                loadedFiles = emptyList()
                storages = emptyList()
                thumbCache.evictAll()
                lastSyncSummary = null
                connectBtn.text = getString(R.string.connect)
                statusText.text = getString(R.string.status_disconnected)
                propsContainer.removeAllViews()
                filesContainer.removeAllViews()
                filesSummaryText.text = "Connect to browse SD card files."
                setBusy(false)
            }
        }
    }

    private fun refreshAllProps() {
        val ptp = client ?: return
        setBusy(true)
        statusText.text = "Refreshing properties..."
        executor.execute {
            runCatching {
                val codes = loadedProps.map { it.code }
                val st = ptp.getStorageInfos()
                st to codes.map { ptp.getDevicePropDesc(it) }
            }.onSuccess { (st, descs) ->
                runOnUiThread {
                    storages = st
                    loadedProps = descs
                    updateStatusHeader(descs.size)
                    renderProps()
                    setBusy(false)
                }
            }.onFailure { err ->
                runOnUiThread {
                    statusText.text = "Refresh failed: ${err.message}"
                    setBusy(false)
                }
            }
        }
    }

    private fun refreshFiles() {
        val ptp = client ?: return
        val epoch = ++thumbEpoch
        setBusy(true)
        filesSummaryText.text = "Scanning camera storage..."
        executor.execute {
            runCatching { ptp.listFiles() }
                .onSuccess { (st, files) ->
                    runOnUiThread {
                        storages = st
                        loadedFiles = files
                        updateStatusHeader(loadedProps.size)
                        renderFiles()
                        setBusy(false)
                        if (files.isNotEmpty() && activeTab == ActiveTab.FILES) {
                            queueThumbnails(files, epoch)
                        }
                    }
                }
                .onFailure { err ->
                    runOnUiThread {
                        filesSummaryText.text = "File list failed: ${err.message}"
                        setBusy(false)
                    }
                }
        }
    }

    private fun queueThumbnails(files: List<PtpObjectInfo>, epoch: Int) {
        val ptp = client ?: return
        executor.execute {
            for (file in files) {
                if (epoch != thumbEpoch || !ptp.isConnected) return@execute
                if (thumbCache.get(file.handle) != null) continue
                if (file.thumbSizeBytes <= 0L && !file.isImage && !file.isVideo) continue
                val bytes = runCatching { ptp.getThumbnail(file.handle) }.getOrNull() ?: continue
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: continue
                thumbCache.put(file.handle, bmp)
                runOnUiThread {
                    if (epoch == thumbEpoch) {
                        val iv = filesContainer.findViewWithTag<ImageView>("thumb_${file.handle}")
                        iv?.setImageBitmap(bmp)
                    }
                }
            }
        }
    }

    private fun renderFiles() {
        filesContainer.removeAllViews()
        val filtered = when (fileFilter) {
            FileFilter.ALL -> loadedFiles
            FileFilter.VIDEOS -> loadedFiles.filter { it.isVideo }
            FileFilter.PHOTOS -> loadedFiles.filter { it.isImage }
        }
        val sdSummary = if (storages.isEmpty()) {
            "No SD card detected"
        } else {
            storages.joinToString {
                "SD: %.1f / %.1f GB free".format(it.freeSpaceBytes / 1e9, it.maxCapacityBytes / 1e9)
            }
        }
        val videos = loadedFiles.count { it.isVideo }
        val photos = loadedFiles.count { it.isImage }
        filesSummaryText.text = "$sdSummary • ${loadedFiles.size} files ($videos videos, $photos photos)"

        filterAllBtn.alpha = if (fileFilter == FileFilter.ALL) 1f else 0.55f
        filterVideosBtn.alpha = if (fileFilter == FileFilter.VIDEOS) 1f else 0.55f
        filterPhotosBtn.alpha = if (fileFilter == FileFilter.PHOTOS) 1f else 0.55f

        if (filtered.isEmpty()) {
            val msg = when {
                client?.isConnected != true -> "Connect to browse SD card files."
                storages.isEmpty() -> "No SD card detected on camera (GetStorageIDs returned 0). Insert a microSD card and tap Refresh."
                loadedFiles.isEmpty() -> "No files found on SD card."
                else -> "No files match this filter."
            }
            filesContainer.addView(TextView(this).apply {
                text = msg
                setPadding(8, 24, 8, 8)
            })
            return
        }

        for (file in filtered) {
            filesContainer.addView(buildFileRow(file))
        }
    }

    private fun buildFileRow(file: PtpObjectInfo): View {
        val density = resources.displayMetrics.density
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(4, (8 * density).toInt(), 4, (8 * density).toInt())
        }

        val thumb = ImageView(this).apply {
            tag = "thumb_${file.handle}"
            layoutParams = LinearLayout.LayoutParams((72 * density).toInt(), (54 * density).toInt()).apply {
                marginEnd = (10 * density).toInt()
            }
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(0xFF1F2727.toInt())
            thumbCache.get(file.handle)?.let { setImageBitmap(it) }
        }
        row.addView(thumb)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val kind = when {
            file.isVideo -> "VIDEO"
            file.isImage -> "PHOTO"
            else -> "0x%04X".format(file.formatCode)
        }
        val res = if (file.imagePixWidth > 0 && file.imagePixHeight > 0) {
            " • ${file.imagePixWidth}x${file.imagePixHeight}"
        } else ""
        col.addView(TextView(this).apply {
            text = file.filename
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
        })
        col.addView(TextView(this).apply {
            text = "$kind • ${formatBytes(file.sizeBytes)}$res"
            textSize = 12f
        })
        if (file.captureDate.isNotEmpty()) {
            col.addView(TextView(this).apply {
                text = file.captureDate
                textSize = 11f
                alpha = 0.7f
            })
        }
        row.addView(col)
        row.setOnClickListener { showFileActions(file) }

        val divider = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
            setBackgroundColor(0x22888888)
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(row)
            addView(divider)
        }
    }

    private fun showFileActions(file: PtpObjectInfo) {
        val items = arrayOf("Download to Phone", "Save & Open", "Delete from Camera")
        AlertDialog.Builder(this)
            .setTitle(file.filename)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> downloadFile(file, openAfter = false)
                    1 -> downloadFile(file, openAfter = true)
                    2 -> confirmDeleteFile(file)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun downloadFile(file: PtpObjectInfo, openAfter: Boolean) {
        val ptp = client ?: return
        thumbEpoch++ // pause thumbnail queue during transfer
        setBusy(true)
        downloadProgress.visibility = View.VISIBLE
        downloadProgress.progress = 0
        filesSummaryText.text = "Downloading ${file.filename}..."

        executor.execute {
            var createdUri: Uri? = null
            runCatching {
                val (collection, relPath) = when {
                    file.isVideo -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_DCIM}/ActionCam"
                    file.isImage -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_DCIM}/ActionCam"
                    else -> MediaStore.Downloads.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_DOWNLOADS}/ActionCam"
                }
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, file.filename)
                    put(MediaStore.MediaColumns.MIME_TYPE, file.mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(collection, values)
                    ?: error("Failed to create MediaStore entry for ${file.filename}")
                createdUri = uri

                val rc = contentResolver.openOutputStream(uri)?.use { out ->
                    ptp.downloadObject(file.handle, out, file.sizeBytes) { done, total ->
                        val denom = if (total > 0L) total else file.sizeBytes
                        val pct = if (denom > 0L) ((done * 100L) / denom).toInt().coerceIn(0, 100) else 0
                        runOnUiThread {
                            downloadProgress.progress = pct
                            filesSummaryText.text = "Downloading ${file.filename}: ${formatBytes(done)} / ${formatBytes(denom)} ($pct%)"
                        }
                    }
                } ?: error("Cannot open output stream")

                if (rc != PtpCodec.RC_OK) {
                    error("GetObject failed (rc=0x%04x)".format(rc))
                }
                val doneValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                contentResolver.update(uri, doneValues, null, null)
                uri
            }.onSuccess { uri ->
                runOnUiThread {
                    downloadProgress.visibility = View.GONE
                    setBusy(false)
                    renderFiles()
                    Toast.makeText(this, "Saved ${file.filename}", Toast.LENGTH_LONG).show()
                    if (openAfter) {
                        val intent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, file.mimeType)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        runCatching { startActivity(intent) }.onFailure {
                            Toast.makeText(this, "No app to open ${file.mimeType}", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }.onFailure { err ->
                createdUri?.let { runCatching { contentResolver.delete(it, null, null) } }
                runOnUiThread {
                    downloadProgress.visibility = View.GONE
                    setBusy(false)
                    renderFiles()
                    Toast.makeText(this, "Download failed: ${err.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun confirmDeleteFile(file: PtpObjectInfo) {
        AlertDialog.Builder(this)
            .setTitle("Delete ${file.filename}?")
            .setMessage("This permanently removes the file from the camera SD card.")
            .setPositiveButton("Delete") { _, _ -> deleteFile(file) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun deleteFile(file: PtpObjectInfo) {
        val ptp = client ?: return
        setBusy(true)
        executor.execute {
            runCatching { ptp.deleteObject(file.handle) }
                .onSuccess { rc ->
                    runOnUiThread {
                        setBusy(false)
                        if (rc == PtpCodec.RC_OK) {
                            Toast.makeText(this, "Deleted ${file.filename}", Toast.LENGTH_SHORT).show()
                            refreshFiles()
                        } else {
                            Toast.makeText(this, "Delete failed (0x%04x)".format(rc), Toast.LENGTH_LONG).show()
                        }
                    }
                }
                .onFailure { err ->
                    runOnUiThread {
                        setBusy(false)
                        Toast.makeText(this, "Delete error: ${err.message}", Toast.LENGTH_LONG).show()
                    }
                }
        }
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1_000_000_000L -> "%.2f GB".format(bytes / 1e9)
        bytes >= 1_000_000L -> "%.1f MB".format(bytes / 1e6)
        bytes >= 1_000L -> "%.1f KB".format(bytes / 1e3)
        else -> "$bytes B"
    }

    private fun syncTimeNow() {
        val ptp = client ?: return
        setBusy(true)
        executor.execute {
            runCatching {
                val before = ptp.getDevicePropDesc(PropertyCatalog.PROP_CAMERA_DATE)
                val (rc, target) = ptp.syncClock()
                val (_, afterVal) = ptp.getDevicePropValue(
                    PropertyCatalog.PROP_CAMERA_DATE,
                    PtpDataType.STRING,
                    PtpDataType.STRING.code,
                )
                Triple(rc, before.currentValue?.rawDisplay() ?: "?", (afterVal?.rawDisplay() ?: target))
            }.onSuccess { (rc, before, after) ->
                runOnUiThread {
                    val msg = if (rc == PtpCodec.RC_OK) {
                        "Clock updated: $before → $after"
                    } else {
                        "Clock sync failed (0x%04x)".format(rc)
                    }
                    lastSyncSummary = msg
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    refreshAllProps()
                }
            }.onFailure { err ->
                runOnUiThread {
                    Toast.makeText(this, "Clock sync error: ${err.message}", Toast.LENGTH_LONG).show()
                    setBusy(false)
                }
            }
        }
    }

    private fun writeProperty(prop: PtpPropDesc, newValue: PtpValue) {
        val ptp = client ?: return
        if (PropertyCatalog.isSafetyLocked(prop.code)) {
            Toast.makeText(this, "Locked for safety", Toast.LENGTH_SHORT).show()
            return
        }
        setBusy(true)
        executor.execute {
            runCatching {
                val rc = ptp.setDevicePropValue(prop.code, prop.dataType, newValue)
                val (rbRc, readback) = ptp.getDevicePropValue(prop.code, prop.dataType, prop.rawDataType)
                Triple(rc, rbRc, readback)
            }.onSuccess { (rc, rbRc, readback) ->
                runOnUiThread {
                    val meta = PropertyCatalog.metaFor(prop.code)
                    if (rc != PtpCodec.RC_OK) {
                        Toast.makeText(
                            this,
                            "${meta.name}: write failed (0x%04x)".format(rc),
                            Toast.LENGTH_LONG,
                        ).show()
                    } else if (rbRc == PtpCodec.RC_OK && readback != null && readback != newValue) {
                        val reqStr = PropertyCatalog.formatValue(prop.code, newValue)
                        val actStr = PropertyCatalog.formatValue(prop.code, readback)
                        Toast.makeText(
                            this,
                            "${meta.name}: camera clamped $reqStr → $actStr",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                    if (rbRc == PtpCodec.RC_OK && readback != null) {
                        loadedProps = loadedProps.map {
                            if (it.code == prop.code) it.copy(currentValue = readback) else it
                        }
                    }
                    updateStatusHeader(loadedProps.size)
                    renderProps()
                    setBusy(false)
                }
            }.onFailure { err ->
                runOnUiThread {
                    Toast.makeText(this, "Write error: ${err.message}", Toast.LENGTH_LONG).show()
                    setBusy(false)
                }
            }
        }
    }

    private fun updateStatusHeader(count: Int) {
        val model = loadedProps.firstOrNull { it.code == PropertyCatalog.PROP_PRODUCT_NAME }
            ?.currentValue?.rawDisplay() ?: "Unknown"
        val fw = loadedProps.firstOrNull { it.code == PropertyCatalog.PROP_FW_VERSION }
            ?.currentValue?.rawDisplay() ?: "?"
        val bat = loadedProps.firstOrNull { it.code == PropertyCatalog.PROP_BATTERY_LEVEL }
            ?.let { PropertyCatalog.formatValue(it.code, it.currentValue) } ?: "?"
        val sd = if (storages.isEmpty()) {
            "No SD"
        } else {
            storages.joinToString { "%.1f/%.1f GB".format(it.freeSpaceBytes / 1e9, it.maxCapacityBytes / 1e9) }
        }
        val netTag = if (boundToWifi) "Wi-Fi" else "default net"
        val line1 = "$model ($fw) • Bat: $bat • $sd • $count props • $netTag"
        statusText.text = if (lastSyncSummary != null) "$line1\n$lastSyncSummary" else line1
    }

    private fun renderProps() {
        propsContainer.removeAllViews()
        val query = searchInput.text.toString().trim().lowercase()
        val showVendor = showVendorSwitch.isChecked

        val filtered = loadedProps.filter { prop ->
            val meta = PropertyCatalog.metaFor(prop.code)
            if (!showVendor && meta.category == PropCategory.OTHER) return@filter false
            if (query.isEmpty()) return@filter true
            val hex = "0x%04x".format(prop.code)
            meta.name.lowercase().contains(query) ||
                hex.contains(query) ||
                (prop.currentValue?.rawDisplay()?.lowercase()?.contains(query) == true)
        }

        if (filtered.isEmpty()) {
            val empty = TextView(this).apply {
                text = if (loadedProps.isEmpty()) "Tap Connect to load properties from camera." else "No matching properties."
                setPadding(8, 24, 8, 8)
            }
            propsContainer.addView(empty)
            return
        }

        val byCat = filtered.groupBy { PropertyCatalog.metaFor(it.code).category }
        for (cat in PropCategory.entries) {
            val group = byCat[cat] ?: continue
            val header = TextView(this).apply {
                text = "${cat.title} (${group.size})"
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setPadding(4, 24, 4, 8)
            }
            propsContainer.addView(header)
            for (prop in group.sortedBy { it.code }) {
                propsContainer.addView(buildPropRow(prop))
            }
        }
    }

    private fun buildPropRow(prop: PtpPropDesc): View {
        val meta = PropertyCatalog.metaFor(prop.code)
        val locked = PropertyCatalog.isSafetyLocked(prop.code)
        val canWrite = prop.writable && !locked && prop.responseCode == PtpCodec.RC_OK &&
            prop.dataType != PtpDataType.UNKNOWN &&
            prop.dataType != PtpDataType.AUINT8 &&
            prop.dataType != PtpDataType.AUINT16 &&
            prop.dataType != PtpDataType.AUINT32

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(8, 12, 8, 12)
        }

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val accessTag = when {
            prop.responseCode != PtpCodec.RC_OK -> "ERR 0x%04x".format(prop.responseCode)
            locked -> "LOCKED"
            canWrite -> "RW"
            else -> "RO"
        }

        val titleView = TextView(this).apply {
            text = "${meta.name}  [0x%04X · $accessTag]".format(prop.code)
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
        }

        val valueText = if (prop.responseCode != PtpCodec.RC_OK) {
            "Unsupported / error (rc=0x%04x)".format(prop.responseCode)
        } else {
            buildString {
                append(PropertyCatalog.formatValue(prop.code, prop.currentValue))
                if (prop.form is PtpForm.Range) {
                    append("  (${prop.form.min.rawDisplay()}..${prop.form.max.rawDisplay()})")
                }
            }
        }

        val subView = TextView(this).apply {
            text = valueText
            textSize = 13f
        }
        textCol.addView(titleView)
        textCol.addView(subView)

        if (!meta.description.isNullOrEmpty()) {
            textCol.addView(TextView(this).apply {
                text = meta.description
                textSize = 11f
                alpha = 0.7f
            })
        }
        row.addView(textCol)

        if (canWrite) {
            val form = prop.form
            val isBinaryToggle = form is PtpForm.Enum &&
                form.values.size == 2 &&
                form.values.all { it is PtpValue.IntVal } &&
                form.values.map { (it as PtpValue.IntVal).value }.toSet() == setOf(0L, 1L)

            when {
                isBinaryToggle -> {
                    val checked = (prop.currentValue as? PtpValue.IntVal)?.value == 1L
                    val sw = SwitchMaterial(this).apply {
                        isChecked = checked
                        setOnCheckedChangeListener { _, isOn ->
                            writeProperty(prop, PtpValue.IntVal(if (isOn) 1L else 0L))
                        }
                    }
                    row.addView(sw)
                }
                form is PtpForm.Enum -> {
                    val btn = Button(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                        text = "Change"
                        setOnClickListener { showEnumDialog(prop, form) }
                    }
                    row.addView(btn)
                    row.setOnClickListener { showEnumDialog(prop, form) }
                }
                prop.dataType == PtpDataType.STRING -> {
                    val btn = Button(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                        text = "Edit"
                        setOnClickListener { showStringDialog(prop) }
                    }
                    row.addView(btn)
                }
                else -> {
                    val btn = Button(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                        text = "Set"
                        setOnClickListener { showNumberDialog(prop) }
                    }
                    row.addView(btn)
                }
            }
        }

        val divider = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
            setBackgroundColor(0x22888888)
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(row)
            addView(divider)
        }
    }

    private fun showEnumDialog(prop: PtpPropDesc, form: PtpForm.Enum) {
        val meta = PropertyCatalog.metaFor(prop.code)
        val labels = form.values.map { PropertyCatalog.formatValue(prop.code, it) }.toTypedArray()
        val checkedIdx = form.values.indexOf(prop.currentValue)
        AlertDialog.Builder(this)
            .setTitle("${meta.name} (0x%04X)".format(prop.code))
            .setSingleChoiceItems(labels, checkedIdx) { dialog, which ->
                dialog.dismiss()
                writeProperty(prop, form.values[which])
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showNumberDialog(prop: PtpPropDesc) {
        val meta = PropertyCatalog.metaFor(prop.code)
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
            setText(prop.currentValue?.rawDisplay() ?: "")
        }
        val hint = if (prop.form is PtpForm.Range) {
            "Range: ${prop.form.min.rawDisplay()}..${prop.form.max.rawDisplay()} (step ${prop.form.step.rawDisplay()})"
        } else {
            "Type: ${prop.dataType.label}"
        }
        AlertDialog.Builder(this)
            .setTitle("${meta.name} (0x%04X)".format(prop.code))
            .setMessage(hint)
            .setView(input)
            .setPositiveButton("Apply") { _, _ ->
                val v = input.text.toString().trim().toLongOrNull()
                if (v == null) {
                    Toast.makeText(this, "Invalid integer", Toast.LENGTH_SHORT).show()
                } else {
                    writeProperty(prop, PtpValue.IntVal(v))
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showStringDialog(prop: PtpPropDesc) {
        val meta = PropertyCatalog.metaFor(prop.code)
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            setText(prop.currentValue?.rawDisplay() ?: "")
        }
        val builder = AlertDialog.Builder(this)
            .setTitle("${meta.name} (0x%04X)".format(prop.code))
            .setView(input)
            .setPositiveButton("Apply") { _, _ ->
                writeProperty(prop, PtpValue.StrVal(input.text.toString()))
            }
            .setNegativeButton("Cancel", null)
        if (prop.code == PropertyCatalog.PROP_CAMERA_DATE) {
            builder.setNeutralButton("Use Device Time") { _, _ -> syncTimeNow() }
        }
        builder.show()
    }
}
