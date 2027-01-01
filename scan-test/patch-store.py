"""Makes a test copy of Store: nobody to sign in, only ReWeb on the page, and a log of every step."""
import pathlib
R = pathlib.Path("mobile/app/src/main/java/com/harithkavish/store")
def sub(f, *pairs):
    p = R / f; s = p.read_text(encoding="utf-8")
    for a, b in pairs:
        assert s.count(a) >= 1, (f, a)
        s = s.replace(a, b, 1)
    p.write_text(s, encoding="utf-8")
LOG = 'android.util.Log.i("STORETEST", '
sub("games/Account.kt", ("fun read(context: Context): Person? {", 'fun read(context: Context): Person? {\n        if (context.packageName.isNotEmpty()) return Person("Test", null)'))
sub("ui/StoreListActivity.kt",
    ("        if (signingIn) return\n        nexusJob?.cancel()", "        if (person != null || signingIn) return\n        nexusJob?.cancel()"),
    (".filter { it.androidBuild != null }", '.filter { it.slug == "reweb" }'),
    ("catalogRepository.fetchManifest(manifestUrl) }", 'catalogRepository.fetchManifest(manifestUrl)?.let { m -> if (java.io.File(getExternalFilesDir(null), "old").exists()) m.copy(version = "0.0.6", apkUrl = m.apkUrl?.replace("0.0.7", "0.0.6"), sizeBytes = 0L) else m } }'),
    ("    private fun onRowAction(row: AppRowState) {", "    private fun onRowAction(row: AppRowState) {\n        " + LOG + '"TAP ${row.displayStatus()} ${row.install}")'),
    ("        if (confirmationOpen) return\n", "        " + LOG + '"next confirmation, open=$confirmationOpen waiting=${Installs.confirmations.value.size}")\n        if (confirmationOpen) return\n'),
    ("        confirmationOpen = try {\n", "        " + LOG + '"dialog opening, before download=$beforeDownload $intent")\n        confirmationOpen = try {\n'),
    ("    override fun onResume() {\n", "    override fun onPause() { super.onPause(); " + LOG + '"screen paused") }\n\n    override fun onResume() {\n        ' + LOG + '"screen resumed")\n'),
)
sub("update/Installs.kt",
    ("        _states.update { it + (slug to state) }", "        if (state !is InstallState.Downloading) " + LOG + '"STATE $state")\n        _states.update { it + (slug to state) }'),
    ("        _states.update { it - slug }", "        " + LOG + '"STATE none")\n        _states.update { it - slug }'),
    ("        var result = attempt(installer, request, upFront)", "        " + LOG + '"asks up front=$upFront silent=${installer.installsSilently(request.packageName)} sdk=${Build.VERSION.SDK_INT}")\n        var result = attempt(installer, request, upFront)\n        ' + LOG + '"RESULT $result")'),
)
sub("update/InstallResultReceiver.kt",
    ("        val beforeDownload = intent.action == ACTION_APPROVAL", "        val beforeDownload = intent.action == ACTION_APPROVAL\n        " + LOG + '"ANDROID status=$status before=$beforeDownload ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")'))
