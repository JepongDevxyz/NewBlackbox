package top.niunaijun.blackboxa.view.clones

import android.app.Activity
import android.content.Intent
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.PopupMenu
import androidx.appcompat.widget.Toolbar
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.afollestad.materialdialogs.MaterialDialog
import com.afollestad.materialdialogs.input.input
import com.google.android.material.floatingactionbutton.FloatingActionButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.fake.frameworks.BAccountManager
import top.niunaijun.blackbox.utils.DiagLog
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.data.CloneRecord
import top.niunaijun.blackboxa.bean.AppInfo
import top.niunaijun.blackboxa.data.CloneRegistry
import top.niunaijun.blackboxa.util.SecureEnv
import top.niunaijun.blackboxa.util.ShortcutUtil
import top.niunaijun.blackboxa.view.base.BaseActivity
import top.niunaijun.blackboxa.view.list.ListActivity
import top.niunaijun.blackboxa.view.main.MainActivity
import top.niunaijun.blackboxa.view.setting.SettingActivity
import java.io.File

/**
 * Phase B home: one unified list of clones.
 *
 * Every clone is a dedicated BlackBox userId (see CloneRegistry), so each
 * entry — "Muse 2", "Muse 3", a renamed "Muse fake" — has fully
 * isolated data. The upstream per-profile pager (MainActivity) is kept
 * and reachable from the menu; nothing is removed.
 */
class ClonesActivity : BaseActivity() {

    private lateinit var registry: CloneRegistry
    private lateinit var adapter: ClonesAdapter
    private lateinit var emptyView: TextView
    private lateinit var progress: ProgressBar
    private lateinit var fab: FloatingActionButton

    private var pendingUserId: Int = -1
    private var serviceCallback: Runnable? = null

    private val labelCache = HashMap<String, String>()
    private val iconCache = HashMap<String, Drawable>()

    private val pickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uid = pendingUserId
        pendingUserId = -1
        if (result.resultCode != Activity.RESULT_OK || uid < 0) return@registerForActivityResult
        val source = result.data?.getStringExtra("source")?.takeIf { it.isNotEmpty() }
            ?: return@registerForActivityResult
        installClone(source, uid)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_clones)
        savedInstanceState?.let { pendingUserId = it.getInt(KEY_PENDING_USER, -1) }

        registry = CloneRegistry(this)

        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        toolbar.title = getString(R.string.app_name)
        toolbar.subtitle = POWERED_BY

        emptyView = findViewById(R.id.emptyView)
        progress = findViewById(R.id.progress)
        fab = findViewById(R.id.fab)

        adapter = ClonesAdapter(
            onRowClick = { record -> launchClone(record) },
            onRowMenu = { anchor, record -> showCloneMenu(anchor, record) }
        )
        val list = findViewById<RecyclerView>(R.id.clonesList)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter

        fab.setOnClickListener {
            // Allocate first so ListActivity can badge against this user;
            // the id stays consumed even if the user backs out (never reused).
            pendingUserId = registry.allocateUserId()
            val intent = Intent(this, ListActivity::class.java)
            intent.putExtra("userID", pendingUserId)
            pickerLauncher.launch(intent)
        }

        showRecords(registry.loadRecords())
    }

    private var validated = false

    override fun onResume() {
        super.onResume()
        // Engine validation runs only AFTER the first frame is on screen and
        // off the main thread. Doing any of this inside onCreate (or inside
        // the service-available callback, which fires synchronously under
        // the core's callback lock) can stall the launch before the window
        // ever draws — the splash-hang fixed here.
        if (!validated) {
            validated = true
            window.decorView.post {
                val callback = Runnable { validateAndRefresh() }
                serviceCallback = callback
                BlackBoxCore.get().addServiceAvailableCallback(callback)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_PENDING_USER, pendingUserId)
    }

    override fun onDestroy() {
        serviceCallback?.let { BlackBoxCore.get().removeServiceAvailableCallback(it) }
        super.onDestroy()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.clones_menu, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.menu_profiles -> {
                MainActivity.start(this)
                true
            }
            R.id.menu_settings -> {
                startActivity(Intent(this, SettingActivity::class.java))
                true
            }
            R.id.menu_diag -> {
                startActivity(Intent(this, DiagLogActivity::class.java))
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    // ------------------------------------------------------------------
    // List state
    // ------------------------------------------------------------------

    private fun showRecords(records: List<CloneRecord>) {
        adapter.submit(records)
        emptyView.visibility = if (records.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun refresh() {
        showRecords(registry.loadRecords())
    }

    private fun validateAndRefresh() {
        val records = registry.loadRecords()
        if (records.isEmpty()) {
            showRecords(records)
            return
        }
        lifecycleScope.launch {
            val kept = withContext(Dispatchers.IO) {
                records.filter { record ->
                    try {
                        BlackBoxCore.get().isInstalled(record.packageName, record.userId)
                    } catch (e: Exception) {
                        true // never prune on uncertainty
                    }
                }
            }
            if (kept.size != records.size) registry.replaceAll(kept)
            showRecords(kept)
        }
    }

    private fun setBusy(busy: Boolean) {
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        fab.isEnabled = !busy
    }

    // ------------------------------------------------------------------
    // Clone operations
    // ------------------------------------------------------------------

    private fun installClone(source: String, userId: Int) {
        // REQUIRE_SECURE_ENV gate (1.3.1): refuse before any install work.
        if (!source.contains("://") && !File(source).isFile
                && SecureEnv.isProtected(packageManager, source)) {
            DiagLog.log("secure-env REFUSED install pkg=$source userId=$userId")
            MaterialDialog(this).show {
                title(res = R.string.protected_title)
                message(text = getString(R.string.protected_msg, hostLabel(source)))
                positiveButton(res = R.string.done)
            }
            lifecycleScope.launch(Dispatchers.IO) {
                try { BlackBoxCore.get().deleteUser(userId) } catch (e: Exception) { }
            }
            return
        }
        setBusy(true)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val core = BlackBoxCore.get()
                    when {
                        source.startsWith("content://") || source.startsWith("file://") ->
                            core.installPackageAsUser(Uri.parse(source), userId)
                        File(source).isFile ->
                            core.installPackageAsUser(File(source), userId)
                        else ->
                            core.installPackageAsUser(source, userId)
                    }
                } catch (e: Exception) {
                    null
                }
            }
            setBusy(false)
            if (result != null && result.success) {
                val pkg = result.packageName ?: source
                // DevxyzClone 1.0.10: record HOW this clone was installed and
                // how many split APKs the engine registered for it. Her phone
                // runs Play split installs (ML base carries 0 native libs -
                // all live in the arm64 split), while the lab used single
                // full APKs; this line settles whether a clone is whole.
                try {
                    val infos = BlackBoxCore.get().getInstalledApplications(0, userId)
                    val mine = infos.firstOrNull { it.packageName == pkg }
                    val splits = mine?.splitSourceDirs?.size ?: -1
                    DiagLog.log("clone-install: userId=" + userId + " pkg=" + pkg
                            + " source=" + source + " splits=" + splits)
                } catch (e: Exception) {
                    DiagLog.log("clone-install: userId=" + userId + " pkg=" + pkg
                            + " source=" + source + " splits=unknown ex=" + e)
                }
                val number = registry.issueNumber(pkg)
                registry.addRecord(CloneRecord(pkg, userId, number, null))
                // Round 8: Google services auto-on for every new clone.
                // Installs the host's own Google packages into this fresh
                // profile through the engine API (no switch, no download),
                // so Google-based sign-ins can work inside the clone.
                setBusy(true)
                val gmsReady = withContext(Dispatchers.IO) {
                    try {
                        val core = BlackBoxCore.get()
                        if (core.isSupportGms() && !core.isInstallGms(userId)) {
                            // DevxyzClone 1.0.10: the InstallResult used to be
                            // discarded here, so a failed GMS install left no
                            // trace beyond ready=false. Log it.
                            val r = core.installGms(userId)
                            DiagLog.log("gms auto-on install: userId=" + userId
                                    + " success=" + r.success + " msg=" + r.msg)
                        }
                        core.isInstallGms(userId)
                    } catch (e: Exception) {
                        DiagLog.log("gms auto-on exception: userId=" + userId + " " + e)
                        false
                    }
                }
                setBusy(false)
                DiagLog.log("gms auto-on: userId=" + userId + " pkg=" + pkg + " ready=" + gmsReady)
                if (!gmsReady) {
                    Toast.makeText(this@ClonesActivity, R.string.gms_auto_on_unavailable, Toast.LENGTH_LONG).show()
                }
                refresh()
                toast(R.string.install_success)
            } else {
                // Clean up the empty dedicated profile a failed install leaves.
                withContext(Dispatchers.IO) {
                    try {
                        BlackBoxCore.get().deleteUser(userId)
                    } catch (e: Exception) {
                        // no-op: deleting a missing user is harmless
                    }
                }
                val msg = result?.msg
                if (msg.isNullOrEmpty()) toast(R.string.install_fail_no_msg)
                else Toast.makeText(this@ClonesActivity, getString(R.string.install_fail, msg), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun launchClone(record: CloneRecord) {
        // Re-check on launch: an update may have added the property.
        if (SecureEnv.isProtected(packageManager, record.packageName)) {
            DiagLog.log("secure-env REFUSED launch pkg=${record.packageName} userId=${record.userId}")
            MaterialDialog(this).show {
                title(res = R.string.protected_title)
                message(text = getString(R.string.protected_msg, displayName(record)))
                positiveButton(res = R.string.done)
            }
            return
        }
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    // 1.3.2 (fix 9): GMS presence per clone launch.
                    // 1.3.3: repair at launch - a clone born GMS-less
                    // (failed auto-on, or created before it) stayed
                    // GMS-less forever; install-if-missing here too.
                    val core = BlackBoxCore.get()
                    var gmsInstalled = try {
                        core.isInstallGms(record.userId)
                    } catch (e: Exception) {
                        false
                    }
                    if (!gmsInstalled) {
                        try {
                            if (core.isSupportGms()) {
                                val r = core.installGms(record.userId)
                                DiagLog.log(
                                    "gms launch-repair userId=${record.userId}" +
                                        " success=${r.success} msg=${r.msg}"
                                )
                                gmsInstalled = core.isInstallGms(record.userId)
                            }
                        } catch (e: Exception) {
                            DiagLog.log("gms launch-repair exception userId=${record.userId} $e")
                        }
                    }
                    DiagLog.log(
                        "cloneLaunch pkg=${record.packageName} userId=${record.userId}" +
                            " gmsInstalled=$gmsInstalled"
                    )
                    BlackBoxCore.get().launchApk(record.packageName, record.userId)
                } catch (e: Exception) {
                    false
                }
            }
            if (!ok) toast(R.string.start_fail)
        }
    }

    private fun deleteClone(record: CloneRecord) {
        setBusy(true)
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                try {
                    val core = BlackBoxCore.get()
                    core.uninstallPackageAsUser(record.packageName, record.userId)
                    core.deleteUser(record.userId)
                } catch (e: Exception) {
                    // Even if the engine call fails, dropping the record keeps
                    // the list consistent; the profile wipe is retried by the
                    // engine's own empty-profile cleanup.
                }
            }
            registry.removeRecord(record.userId)
            setBusy(false)
            refresh()
            toast(R.string.remove_success)
        }
    }

    private fun clearCloneData(record: CloneRecord) {
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                try {
                    BlackBoxCore.get().clearPackage(record.packageName, record.userId)
                } catch (e: Exception) {
                    // ignore: toast below still reflects the user intent path
                }
            }
            toast(R.string.clear_success)
        }
    }

    // ------------------------------------------------------------------
    // Per-clone menu: rename / reset name / clear data / delete
    // ------------------------------------------------------------------

    private fun showCloneMenu(anchor: View, record: CloneRecord) {
        val popup = PopupMenu(this, anchor)
        popup.menuInflater.inflate(R.menu.clone_item_menu, popup.menu)
        popup.menu.findItem(R.id.clone_reset_name).isVisible = record.customName != null
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.clone_open -> {
                    launchClone(record)
                    true
                }
                R.id.clone_shortcut -> {
                    // ShortcutActivity launches pkg+userId, i.e. this exact clone.
                    ShortcutUtil.createShortcut(
                        this, record.userId,
                        AppInfo(displayName(record), hostIcon(record.packageName),
                            record.packageName, "", false)
                    )
                    true
                }
                R.id.clone_login_test -> {
                    showLoginTest(record)
                    true
                }
                R.id.clone_rename -> {
                    showRenameDialog(record)
                    true
                }
                R.id.clone_reset_name -> {
                    registry.setCustomName(record.userId, null)
                    refresh()
                    true
                }
                R.id.clone_clear -> {
                    MaterialDialog(this).show {
                        title(res = R.string.app_clear)
                        message(text = getString(R.string.app_clear_hint, displayName(record)))
                        positiveButton(res = R.string.done) { clearCloneData(record) }
                        negativeButton(res = R.string.cancel)
                    }
                    true
                }
                R.id.clone_delete -> {
                    MaterialDialog(this).show {
                        title(res = R.string.clone_delete)
                        message(text = getString(R.string.clone_delete_hint, displayName(record)))
                        positiveButton(res = R.string.done) { deleteClone(record) }
                        negativeButton(res = R.string.cancel)
                    }
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    // DevxyzClone 1.3.2 (fix 10): host-side login self-test. Screenshot-
    // able dialog; honest that host checks cannot prove in-clone login.
    private fun showLoginTest(record: CloneRecord) {
        lifecycleScope.launch {
            val report = withContext(Dispatchers.IO) {
                val core = BlackBoxCore.get()
                val gms = try {
                    core.isInstalled("com.google.android.gms", record.userId)
                } catch (e: Exception) {
                    false
                }
                // DevxyzClone 1.3.3: GMS version in clone vs host, and a
                // computed availability verdict mirroring
                // GoogleApiAvailability's checks against the answers the
                // clone's PM would give (presence, enabled, version).
                // Computed, not faked: no Play Services lib on classpath.
                val cloneGmsPi = if (gms) try {
                    BlackBoxCore.getBPackageManager()
                        .getPackageInfo("com.google.android.gms", 0, record.userId)
                } catch (e: Exception) {
                    null
                } else null
                val hostGmsPi = try {
                    packageManager.getPackageInfo("com.google.android.gms", 0)
                } catch (e: Exception) {
                    null
                }
                fun piVersion(pi: android.content.pm.PackageInfo?): String {
                    if (pi == null) return "WALA"
                    val code = if (android.os.Build.VERSION.SDK_INT >= 28) {
                        pi.longVersionCode
                    } else {
                        pi.versionCode.toLong()
                    }
                    return "${pi.versionName ?: "?"} ($code)"
                }
                val gmsVerdict = when {
                    !gms || cloneGmsPi == null ->
                        "SERVICE_MISSING (1) - wala sa clone"
                    cloneGmsPi.applicationInfo?.enabled == false ->
                        "SERVICE_DISABLED (3)"
                    cloneGmsPi.versionCode <= 0 ->
                        "SERVICE_VERSION_UPDATE_REQUIRED (2) - version 0 ang sagot ng clone PM"
                    else -> "SUCCESS (0) - ayon sa clone PM answers"
                }
                // DevxyzClone 1.3.4: account/authenticator/GMS-component
                // evidence. Account NAMES are never shown or logged -
                // counts and types only (screenshot-safe).
                val bpm = BlackBoxCore.getBPackageManager()
                fun resolveLabel(ri: android.content.pm.ResolveInfo?): String {
                    if (ri == null) return "WALA (hindi ma-resolve)"
                    val ai = ri.activityInfo
                    if (ai != null) return ai.packageName + "/" + ai.name
                    val si = ri.serviceInfo
                    if (si != null) return si.packageName + "/" + si.name
                    return "na-resolve pero walang component info"
                }
                // GMS broker service (auth token broker entry point).
                val gmsBroker = try {
                    resolveLabel(
                        bpm.resolveService(
                            Intent("com.google.android.gms.auth.service.START")
                                .setPackage("com.google.android.gms"),
                            0, null, record.userId
                        )
                    )
                } catch (e: Exception) {
                    "hindi mabasa (" + e.javaClass.simpleName + ")"
                }
                // SignInHub activity (Google Sign-In UI entry point).
                val signInHub = try {
                    val hub = android.content.ComponentName(
                        "com.google.android.gms",
                        "com.google.android.gms.auth.api.signin.internal.SignInHubActivity"
                    )
                    val info = bpm.getActivityInfo(hub, 0, record.userId)
                    if (info != null) {
                        info.packageName + "/" + info.name +
                            if (info.enabled) " (enabled)" else " (DISABLED)"
                    } else {
                        "WALA (hindi ma-resolve)"
                    }
                } catch (e: Exception) {
                    "hindi mabasa (" + e.javaClass.simpleName + ")"
                }
                // com.google authenticator service inside virtual GMS.
                val gmsAuthenticator = try {
                    resolveLabel(
                        bpm.resolveService(
                            Intent("android.accounts.AccountAuthenticator")
                                .setPackage("com.google.android.gms"),
                            0, null, record.userId
                        )
                    )
                } catch (e: Exception) {
                    "hindi mabasa (" + e.javaClass.simpleName + ")"
                }
                // Virtual GMS component counts (cheap: one package-info
                // call). Null arrays = hindi mabasa, never faked as 0.
                val gmsComponents = try {
                    val pi = bpm.getPackageInfo(
                        "com.google.android.gms",
                        android.content.pm.PackageManager.GET_ACTIVITIES or
                            android.content.pm.PackageManager.GET_SERVICES or
                            android.content.pm.PackageManager.GET_RECEIVERS or
                            android.content.pm.PackageManager.GET_PROVIDERS,
                        record.userId
                    )
                    val acts = pi?.activities
                    if (pi == null || acts == null) {
                        "hindi mabasa"
                    } else {
                        "activities=" + acts.size +
                            " services=" + (pi.services?.size ?: -1) +
                            " receivers=" + (pi.receivers?.size ?: -1) +
                            " providers=" + (pi.providers?.size ?: -1)
                    }
                } catch (e: Exception) {
                    "hindi mabasa (" + e.javaClass.simpleName + ")"
                }
                // Accounts visible in this clone + authenticator types,
                // via the engine account service with this clone's
                // userId. Honest limit: getAuthenticatorTypes answers
                // from the engine's global authenticator cache (the
                // service ignores userId there), so that list is NOT
                // per-clone proof; the account counts ARE per-clone.
                var accountTotal = -1
                var accountByType = "hindi mabasa"
                var authenticatorTypes = "hindi mabasa"
                var googleAuthenticator = "hindi mabasa"
                try {
                    val acctService = BAccountManager.get().service
                    if (acctService == null) {
                        accountByType = "hindi mabasa (account service wala)"
                        authenticatorTypes = "hindi mabasa (account service wala)"
                        googleAuthenticator = "hindi mabasa (account service wala)"
                    } else {
                        val descs = acctService.getAuthenticatorTypes(record.userId)
                        val types = LinkedHashSet<String>()
                        val descLabels = ArrayList<String>()
                        if (descs != null) {
                            for (d in descs) {
                                if (d.type != null) {
                                    types.add(d.type)
                                    descLabels.add(d.type + " (" + d.packageName + ")")
                                }
                            }
                        }
                        authenticatorTypes = if (descLabels.isEmpty()) {
                            "WALA (0)"
                        } else {
                            descLabels.size.toString() + ": " +
                                descLabels.joinToString(", ")
                        }
                        googleAuthenticator = if (types.contains("com.google")) {
                            "MERON (com.google)"
                        } else {
                            "WALA (walang com.google sa listahan)"
                        }
                        // Always probe com.google even if the authenticator
                        // list is empty - accounts can exist without the
                        // cache listing their authenticator.
                        types.add("com.google")
                        var total = 0
                        val perType = ArrayList<String>()
                        for (type in types) {
                            val accounts = try {
                                acctService.getAccountsAsUser(type, record.userId)
                            } catch (e: Exception) {
                                null
                            }
                            val count = accounts?.size ?: -1
                            if (count > 0) {
                                total += count
                                perType.add(type + "=" + count)
                            }
                        }
                        accountTotal = total
                        accountByType = if (perType.isEmpty()) {
                            "0 (walang account na nakikita sa clone)"
                        } else {
                            total.toString() + " (" + perType.joinToString(", ") + ")"
                        }
                    }
                } catch (e: Exception) {
                    DiagLog.log(
                        "loginTest account probe failed userId=" + record.userId +
                            " err=" + e
                    )
                }
                val webViewPkg = try {
                    if (android.os.Build.VERSION.SDK_INT >= 26) {
                        android.webkit.WebView.getCurrentWebViewPackage()?.packageName
                    } else {
                        null
                    }
                } catch (e: Exception) {
                    null
                }
                val internet = checkSelfPermission(android.Manifest.permission.INTERNET) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED
                val cloneCount = try {
                    registry.loadRecords().size
                } catch (e: Exception) {
                    -1
                }
                val running = try {
                    val am = getSystemService(android.app.ActivityManager::class.java)
                    am?.runningAppProcesses?.count {
                        it.processName.startsWith(packageName + ":p")
                    } ?: -1
                } catch (e: Exception) {
                    -1
                }
                val text = buildString {
                    append("Clone: ").append(displayName(record)).append("\n")
                    append("Package: ").append(record.packageName).append("\n")
                    append("Google services (GMS) sa clone: ")
                        .append(if (gms) "MERON" else "WALA").append("\n")
                    append("GMS version sa clone: ").append(piVersion(cloneGmsPi)).append("\n")
                    append("GMS version sa phone: ").append(piVersion(hostGmsPi)).append("\n")
                    append("GMS availability (computed): ").append(gmsVerdict).append("\n")
                    append("GMS broker service sa clone: ").append(gmsBroker).append("\n")
                    append("SignInHub activity sa clone: ").append(signInHub).append("\n")
                    append("GMS authenticator service: ").append(gmsAuthenticator).append("\n")
                    append("Virtual GMS components: ").append(gmsComponents).append("\n")
                    append("Accounts na nakikita sa clone: ").append(accountByType).append("\n")
                    append("Authenticator types (global cache ng engine, hindi per-clone): ")
                        .append(authenticatorTypes).append("\n")
                    append("com.google authenticator: ").append(googleAuthenticator).append("\n")
                    append("WebView provider: ").append(webViewPkg ?: "hindi mabasa").append("\n")
                    append("INTERNET permission ng DevxyzClone: ")
                        .append(if (internet) "GRANTED" else "DENIED").append("\n")
                    append("Bilang ng clones: ").append(cloneCount).append("\n")
                    append("Clone processes tumatakbo: ").append(running)
                        .append(" / 100").append("\n\n")
                    append(
                        "Paalala: host-side check lang ito. Hindi nito napapatunayan " +
                            "na gagana ang login sa loob ng clone - ang totoong test " +
                            "ay mag-login sa clone mismo. I-screenshot ito at ipadala " +
                            "kasama ng Diagnostic Log kung ayaw pa rin mag-login."
                    )
                }
                DiagLog.log(
                    "loginTest pkg=${record.packageName} userId=${record.userId}" +
                        " gms=$gms cloneGms=${piVersion(cloneGmsPi)}" +
                        " hostGms=${piVersion(hostGmsPi)} verdict=$gmsVerdict" +
                        " webview=$webViewPkg internet=$internet" +
                        " clones=$cloneCount running=$running" +
                        " gmsBroker=$gmsBroker signInHub=$signInHub" +
                        " gmsAuthenticator=$gmsAuthenticator" +
                        " gmsComponents=$gmsComponents" +
                        " accountTotal=$accountTotal accountByType=$accountByType" +
                        " authenticatorTypes=$authenticatorTypes" +
                        " googleAuthenticator=$googleAuthenticator"
                )
                text
            }
            MaterialDialog(this@ClonesActivity).show {
                title(text = "Login Test - ${displayName(record)}")
                message(text = report)
                positiveButton(res = R.string.done)
            }
        }
    }

    private fun showRenameDialog(record: CloneRecord) {
        MaterialDialog(this).show {
            title(res = R.string.clone_rename)
            input(
                hintRes = R.string.clone_rename,
                prefill = displayName(record)
            ) { _, input ->
                val name = input.toString().trim()
                if (name.isEmpty()) {
                    toast(R.string.clone_name_empty)
                } else {
                    registry.setCustomName(record.userId, name)
                    refresh()
                }
            }
            positiveButton(res = R.string.done)
            negativeButton(res = R.string.cancel)
        }
    }

    // ------------------------------------------------------------------
    // Labels and icons (from the host's own copy of the app)
    // ------------------------------------------------------------------

    fun displayName(record: CloneRecord): String {
        record.customName?.let { return it }
        return "${hostLabel(record.packageName)} ${record.number}"
    }

    private fun hostLabel(pkg: String): String {
        labelCache[pkg]?.let { return it }
        val label = try {
            val pm = packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) {
            pkg
        }
        labelCache[pkg] = label
        return label
    }

    fun hostIcon(pkg: String): Drawable {
        iconCache[pkg]?.let { return it }
        val icon = try {
            packageManager.getApplicationIcon(pkg)
        } catch (e: Exception) {
            ContextCompat.getDrawable(this, android.R.drawable.sym_def_app_icon)
                ?: packageManager.defaultActivityIcon
        }
        iconCache[pkg] = icon
        return icon
    }

    private fun toast(res: Int) {
        Toast.makeText(this, res, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val KEY_PENDING_USER = "pendingUserId"
        private const val POWERED_BY = "Powered by Jepong Devxyz"
    }
}

/** RecyclerView adapter for the unified clone list. */
class ClonesAdapter(
    private val onRowClick: (CloneRecord) -> Unit,
    private val onRowMenu: (View, CloneRecord) -> Unit
) : RecyclerView.Adapter<ClonesAdapter.CloneVH>() {

    private var rows: List<CloneRecord> = emptyList()

    fun submit(records: List<CloneRecord>) {
        rows = records
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CloneVH {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_clone, parent, false)
        return CloneVH(view)
    }

    override fun getItemCount(): Int = rows.size

    override fun onBindViewHolder(holder: CloneVH, position: Int) {
        val record = rows[position]
        val activity = holder.itemView.context as? ClonesActivity
        holder.name.text = activity?.displayName(record) ?: record.packageName
        holder.pkg.text = record.packageName
        holder.icon.setImageDrawable(activity?.hostIcon(record.packageName))
        holder.itemView.setOnClickListener { onRowClick(record) }
        holder.itemView.setOnLongClickListener {
            onRowMenu(holder.itemView, record)
            true
        }
        holder.overflow.setOnClickListener { onRowMenu(it, record) }
    }

    class CloneVH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val icon: ImageView = itemView.findViewById(R.id.cloneIcon)
        val name: TextView = itemView.findViewById(R.id.cloneName)
        val pkg: TextView = itemView.findViewById(R.id.clonePkg)
        val overflow: ImageButton = itemView.findViewById(R.id.cloneOverflow)
    }
}
