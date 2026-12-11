                    .openConnection() as HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.setRequestProperty("User-Agent", "GalaxyProgApp")
                if (conn.responseCode != 200) return@Thread
                val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val latest = json.getString("tag_name").filter { it.isDigit() }.toIntOrNull()
                    ?: return@Thread
                if (latest <= currentVersionCode()) return@Thread
                val assets = json.getJSONArray("assets")
                var apkUrl: String? = null
                for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    if (a.getString("name").endsWith(".apk")) {
                        apkUrl = a.getString("browser_download_url")
                        break
                    }
                }
                val url = apkUrl ?: return@Thread
                runOnUiThread { if (!isFinishing) showUpdateDialog(url) }
            } catch (_: Exception) {
            }
        }.start()
    }

    private fun showUpdateDialog(url: String) {
        AlertDialog.Builder(this)
            .setTitle("Доступно обновление")
            .setMessage("Вышла новая версия приложения. Обновить сейчас?")
            .setPositiveButton("Обновить") { _, _ -> startDownload(url) }
            .setNegativeButton("Позже", null)
            .show()
    }

    private fun startDownload(url: String) {
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            Toast.makeText(
                this,
                "Разрешите установку из этого источника, затем перезапустите приложение",
                Toast.LENGTH_LONG
            ).show()
            startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
            )
            return
        }
        val file = File(getExternalFilesDir(null), "update.apk")
        if (file.exists()) file.delete()
        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle("Galaxy Progressive")
            .setDescription("Загрузка обновления")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setDestinationInExternalFilesDir(this, null, "update.apk")
        val dm = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
        downloadId = dm.enqueue(request)
        Toast.makeText(this, "Загрузка обновления…", Toast.LENGTH_SHORT).show()
    }

    private val onDownloaded = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            if (id != downloadId) return
            val dm = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
            val c = dm.query(DownloadManager.Query().setFilterById(id))
            var ok = false
            if (c.moveToFirst()) {
                val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                ok = status == DownloadManager.STATUS_SUCCESSFUL
            }
            c.close()
            if (ok) installApk()
        }
    }

    private fun installApk() {
        val file = File(getExternalFilesDir(null), "update.apk")
        if (!file.exists()) return
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }

    // ---------- Системное ----------

    override fun onDestroy() {
        try { unregisterReceiver(onDownloaded) } catch (_: Exception) {}
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }
}
