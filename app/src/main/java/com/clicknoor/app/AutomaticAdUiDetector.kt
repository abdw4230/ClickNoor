package com.clicknoor.app

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.widget.TextView
import android.widget.LinearLayout
import android.widget.Button
import android.view.WindowManager
import android.view.Gravity
import android.graphics.drawable.GradientDrawable
import android.graphics.Typeface
import android.graphics.Color
import android.content.ClipData
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONObject
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap

/**
 * Detects ad-related UI exposed by Android's accessibility tree.
 *
 * This deliberately does not capture screenshots or inspect pixels. An absent
 * accessibility marker is reported as "not_observable", never as proof that
 * an app contains no ads or that DNS blocking removed them.
 */
object AutomaticAdUiDetector {
    // Keep ordinary UI scans lightweight, but prioritize a positive ad signal.
    // Ad-related Accessibility events should not wait behind the normal scan throttle.
    private const val DEBOUNCE_MS = 180L
    private const val AD_SIGNAL_SCAN_DELAY_MS = 45L
    private const val AD_SIGNAL_FRESHNESS_MS = 700L
    private const val MIN_SCAN_INTERVAL_MS = 650L
    private const val MAX_NODES = 450
    private const val MAX_DEPTH = 18
    private const val DIAGNOSTICS_PREFS = "clicknoor_diagnostics"
    private const val ACTIVE_COMPARISON_KEY = "active_automatic_ad_comparison"

    private val handler = Handler(Looper.getMainLooper())
    private val pending = ConcurrentHashMap<String, Runnable>()
    private val lastScanAt = ConcurrentHashMap<String, Long>()
    private val lastState = ConcurrentHashMap<String, String>()
    private val rootRetryCount = ConcurrentHashMap<String, Int>()
    private data class EventSignal(val state: String, val confidence: String, val evidence: String, val at: Long)
    private val recentEventSignals = ConcurrentHashMap<String, EventSignal>()
    private val baselinePackages = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var comparisonSessionStartedAt = 0L
    private val floatingOverlays = ConcurrentHashMap<String, android.view.View>()
    private val floatingOverlayManagers = ConcurrentHashMap<String, WindowManager>()
    private val recurringScans = ConcurrentHashMap<String, Runnable>()

    private val adTextMarkers = listOf(
        "sponsored", "advertisement", "ad choices", "why this ad",
        "paid promotion", "promoted content", "إعلان ممول", "اعلان ممول",
        "محتوى إعلاني", "محتوى اعلاني", "برعاية"
    )
    private val opportunityMarkers = listOf(
        "watch an ad", "watch ad", "watch video", "rewarded video",
        "مشاهدة إعلان", "مشاهدة اعلان", "شاهد إعلان", "شاهد اعلان",
        "إعلان للحصول", "اعلان للحصول"
    )
    private val adClassMarkers = listOf("adview", "nativeadview", "nativead", "bannerad")
    // SDK-owned banner/ad-choice containers can expose no visible label at all.
    // Treat these as structural ad-slot evidence, not as proof of an impression.
    private val adSdkClassMarkers = listOf(
        "com.google.android.gms.ads", "com.google.ads",
        "com.facebook.ads", "com.unity3d.services.banners",
        "com.applovin", "com.ironsource", "com.startapp",
        "com.chartboost", "com.vungle", "com.mbridge",
        "com.bytedance.sdk.openadsdk", "com.pangle", "audiencenetworkactivity",
        "ttfullscreenexpressvideoactivity", "ttfullscreeninterstitialactivity",
        "ttfullscreenfeedactivity", "ttrewardvideoactivity"
    )
    private val adIdMarkers = listOf(
        "ad_view", "adview", "ad_container", "adcontainer", "ad_banner",
        "adbanner", "native_ad", "nativead", "banner_ad", "bannerad",
        "ad_unit", "adunit", "ad_frame", "adframe", "ad_iframe", "adiframe",
        "ad_slot", "adslot", "advertisement", "ad_choices", "adchoices",
        "google_ads", "googleads", "admob", "fb_ad", "facebook_ad",
        "unity_ads", "unityads", "applovin_ad", "pangle_ad"
    )
    // Strong resource-ID signatures seen in real ad WebViews. A populated
    // iframe/card wrapper is evidence of rendered ad UI, unlike a generic slot.
    private val adCreativeIdMarkers = listOf(
        "ad_iframe", "adiframe", "advertisement-card-wrapper",
        "advertisement_card_wrapper", "advertisementcardwrapper"
    )

    private fun isEligibleUserApp(service: AccessibilityService, pkg: String): Boolean {
        if (pkg.isBlank() || pkg == service.packageName || pkg == "android" ||
            pkg.startsWith("com.android.systemui")) return false
        return try {
            val info = service.packageManager.getApplicationInfo(pkg, 0)
            val systemFlags = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
            if ((info.flags and systemFlags) != 0) return false

            val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val homePackage = service.packageManager.resolveActivity(homeIntent, 0)
                ?.activityInfo?.packageName
            pkg != homePackage
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Keep the exact same third-party package across both phases. The baseline
     * package set is reset for each comparison session. This prevents launcher,
     * Settings, ClickNoor, and unrelated apps opened after filtering starts from
     * contaminating the target application's before/after evidence.
     */
    private fun belongsToCurrentComparison(service: AccessibilityService, pkg: String): Boolean {
        val prefs = service.getSharedPreferences(DIAGNOSTICS_PREFS, android.content.Context.MODE_PRIVATE)
        val session = try {
            prefs.getString(ACTIVE_COMPARISON_KEY, null)?.let { JSONObject(it) }
        } catch (_: Exception) { null }
        if (session == null || !session.optBoolean("active", false)) return true

        val startedAt = session.optLong("startedAt", 0L)
        if (startedAt != comparisonSessionStartedAt) {
            synchronized(this) {
                if (startedAt != comparisonSessionStartedAt) {
                    baselinePackages.clear()
                    comparisonSessionStartedAt = startedAt
                }
            }
        }

        val filterRunning = service.getSharedPreferences("clicknoor_ai_learning", android.content.Context.MODE_PRIVATE)
            .getBoolean("clickNoorDnsVpnRunning", false)
        val targetPackage = session.optString("targetPackage", "")
        if (!filterRunning) {
            if (targetPackage.isBlank()) {
                synchronized(this) {
                    val latestRaw = prefs.getString(ACTIVE_COMPARISON_KEY, null)
                    val latest = try { latestRaw?.let { JSONObject(it) } } catch (_: Exception) { null }
                    if (latest != null && latest.optBoolean("active", false) &&
                        latest.optString("targetPackage").isBlank()) {
                        latest.put("targetPackage", pkg)
                        prefs.edit().putString(ACTIVE_COMPARISON_KEY, latest.toString()).commit()
                    }
                }
            }
            val lockedPackage = try {
                prefs.getString(ACTIVE_COMPARISON_KEY, null)?.let { JSONObject(it).optString("targetPackage") }.orEmpty()
            } catch (_: Exception) { "" }
            if (lockedPackage == pkg) baselinePackages.add(pkg)
            return lockedPackage == pkg
        }
        return targetPackage.isNotBlank() && pkg == targetPackage
    }

    /**
     * Accessibility events can expose the ad label or ad-view resource ID even
     * when the later root-window traversal omits that node (common with rebuilt
     * WebView/SDK surfaces). Keep only a short-lived, privacy-safe classification;
     * never persist the actual UI text.
     */
    private fun collectEventSignal(service: AccessibilityService, event: AccessibilityEvent, pkg: String) {
        val source = try { event.source } catch (_: Exception) { null }
        var sourceClass = ""
        var sourceId = ""
        var sourceChildren = 0
        var sourceVisible = true
        try {
            if (source != null) {
                sourceClass = source.className?.toString().orEmpty().lowercase()
                sourceId = source.viewIdResourceName?.lowercase().orEmpty()
                sourceChildren = source.childCount
                sourceVisible = source.isVisibleToUser
            }
        } catch (_: Exception) {
            sourceVisible = false
        } finally {
            try { source?.recycle() } catch (_: Exception) { }
        }
        val eventClass = event.className?.toString().orEmpty().lowercase()
        val eventText = buildString {
            try { event.text.forEach { append(it?.toString().orEmpty()).append(' ') } } catch (_: Exception) { }
            try { append(event.contentDescription?.toString().orEmpty()) } catch (_: Exception) { }
        }.lowercase()
        val combined = "$eventText $sourceClass $eventClass"
        val labelMatch = adTextMarkers.any { combined.contains(it) }
        val opportunityMatch = opportunityMarkers.any { combined.contains(it) }
        val classMatch = adClassMarkers.any { sourceClass.contains(it) || eventClass.contains(it) }
        val sdkClassMatch = adSdkClassMarkers.any { sourceClass.contains(it) || eventClass.contains(it) }
        val idMatch = adIdMarkers.any { sourceId.contains(it) }
        val creativeIdMatch = adCreativeIdMarkers.any { sourceId.contains(it) }
        // A foreground transition into a known Pangle/TT fullscreen ad Activity
        // is stronger than an empty SDK slot: the SDK has opened its ad surface.
        // Keep confidence medium because Activity identity alone cannot prove
        // that creative pixels were successfully rendered.
        val fullScreenAdActivityMatch =
            event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                (eventClass.contains("ttfullscreen") ||
                    eventClass.contains("ttrewardvideoactivity"))
        if (!sourceVisible && source != null && !fullScreenAdActivityMatch) return

        // Preserve only structural identity from the event source. This helps
        // identify which ad SDK/view generated a positive signal when the later
        // root traversal cannot retrieve the same WebView/custom node. Never
        // persist event text, descriptions, or user-entered content.
        // Keep fully-qualified SDK/activity class names: package prefixes identify
        // the component owner and are essential for later ad-source investigation.
        val safeSourceClass = sourceClass.take(180)
        val safeEventClass = eventClass.take(180)
        val safeSourceId = sourceId.take(160)
        val structuralIdentity = listOf(
            safeSourceClass.takeIf { it.isNotBlank() }?.let { "source_class=$it" },
            safeEventClass.takeIf { it.isNotBlank() }?.let { "event_class=$it" },
            safeSourceId.takeIf { it.isNotBlank() }?.let { "source_view_id=$it" }
        ).filterNotNull().joinToString(";").take(300)
        val signal = when {
            labelMatch -> EventSignal("ad_visible", "high",
                "accessibility_event_ad_label" + if (structuralIdentity.isNotBlank()) ";$structuralIdentity" else "",
                SystemClock.elapsedRealtime())
            fullScreenAdActivityMatch -> EventSignal("ad_visible", "medium",
                "accessibility_event_fullscreen_ad_activity" + if (structuralIdentity.isNotBlank()) ";$structuralIdentity" else "",
                SystemClock.elapsedRealtime())
            (creativeIdMatch && sourceChildren > 0) ||
                ((classMatch || sdkClassMatch) && (sourceChildren > 0 || eventText.isNotBlank() ||
                eventClass.contains("audiencenetworkactivity"))) ->
                EventSignal("ad_visible", "medium",
                    "accessibility_event_populated_ad_view" + if (structuralIdentity.isNotBlank()) ";$structuralIdentity" else "",
                    SystemClock.elapsedRealtime())
            idMatch || classMatch || sdkClassMatch ->
                EventSignal("ad_slot_empty_or_unfilled", "medium",
                    "accessibility_event_ad_container" + if (structuralIdentity.isNotBlank()) ";$structuralIdentity" else "",
                    SystemClock.elapsedRealtime())
            opportunityMatch ->
                EventSignal("rewarded_ad_action_available", "medium",
                    "accessibility_event_rewarded_action" + if (structuralIdentity.isNotBlank()) ";$structuralIdentity" else "",
                    SystemClock.elapsedRealtime())
            else -> null
        } ?: return

        recentEventSignals[pkg] = signal
        if (signal.state == "ad_visible" || signal.state == "ad_slot_empty_or_unfilled") {
            ClickNoorAdSourceTracker.recordAdUiSignal(
                service, pkg, signal.state, signal.confidence, signal.evidence,
                sourceClass, eventClass, sourceId, event.eventType
            )
        }
    }

    fun onAccessibilityEvent(service: AccessibilityService, event: AccessibilityEvent) {
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> Unit
            else -> return
        }
        val pkg = event.packageName?.toString()?.trim().orEmpty()
        if (!isEligibleUserApp(service, pkg) || !belongsToCurrentComparison(service, pkg)) return
        collectEventSignal(service, event, pkg)
        // A positive ad impression/container signal is time-sensitive. Run a
        // prioritized tree scan almost immediately instead of waiting for the
        // ordinary debounce or minimum scan interval.
        val signal = recentEventSignals[pkg]
        val urgentAdSignal = signal?.state == "ad_visible" &&
            SystemClock.elapsedRealtime() - signal.at <= AD_SIGNAL_FRESHNESS_MS

        pending.remove(pkg)?.let { handler.removeCallbacks(it) }
        val task = Runnable {
            pending.remove(pkg)
            val now = SystemClock.elapsedRealtime()
            val elapsed = now - (lastScanAt[pkg] ?: 0L)
            if (!urgentAdSignal && elapsed < MIN_SCAN_INTERVAL_MS) {
                val retry = Runnable {
                    pending.remove(pkg)
                    scan(service, pkg)
                }
                pending[pkg] = retry
                handler.postDelayed(retry, MIN_SCAN_INTERVAL_MS - elapsed)
            } else {
                scan(service, pkg)
            }
        }
        pending[pkg] = task
        handler.postDelayed(task, if (urgentAdSignal) AD_SIGNAL_SCAN_DELAY_MS else DEBOUNCE_MS)
    }

    /** Periodic foreground sampling while DNS protection is active, without a comparison session. */
    fun monitorForeground(service: AccessibilityService) {
        if (!service.getSharedPreferences("clicknoor_ai_learning", android.content.Context.MODE_PRIVATE)
                .getBoolean("clickNoorDnsVpnRunning", false)) return
        val root = try { service.rootInActiveWindow } catch (_: Exception) { null } ?: return
        val pkg = try { root.packageName?.toString().orEmpty() } catch (_: Exception) { "" }
        try { root.recycle() } catch (_: Exception) { }
        if (!isEligibleUserApp(service, pkg)) return
        val now = SystemClock.elapsedRealtime()
        if (now - (lastScanAt[pkg] ?: 0L) >= 1200L) scan(service, pkg)
    }

    /**
     * rootInActiveWindow can point at ClickNoor's overlay, the launcher, or a
     * transient system window even when the triggering event came from the
     * target app. Search the retrievable windows for the exact event package
     * before declaring the sample unavailable.
     */
    private fun findTargetRoot(
        service: AccessibilityService,
        expectedPackage: String
    ): AccessibilityNodeInfo? {
        val active = try { service.rootInActiveWindow } catch (_: Exception) { null }
        if (active != null) {
            val activePackage = try { active.packageName?.toString().orEmpty() } catch (_: Exception) { "" }
            if (activePackage == expectedPackage) return active
            try { active.recycle() } catch (_: Exception) { }
        }

        val windows = try { service.windows } catch (_: Exception) { emptyList<android.view.accessibility.AccessibilityWindowInfo>() }
        for (window in windows) {
            var candidate: AccessibilityNodeInfo? = null
            try {
                candidate = window.root
                val candidatePackage = candidate?.packageName?.toString().orEmpty()
                if (candidate != null && candidatePackage == expectedPackage) {
                    return candidate
                }
            } catch (_: Exception) {
                // A window may disappear while its root is being requested.
            } finally {
                if (candidate != null) {
                    val candidatePackage = try { candidate.packageName?.toString().orEmpty() } catch (_: Exception) { "" }
                    if (candidatePackage != expectedPackage) {
                        try { candidate.recycle() } catch (_: Exception) { }
                    }
                }
                try { window.recycle() } catch (_: Exception) { }
            }
        }
        return null
    }

    private fun scan(service: AccessibilityService, expectedPackage: String) {
        val root = try { findTargetRoot(service, expectedPackage) } catch (error: Exception) {
            ClickNoorDiagnostics.log(service, "ad_ui_auto", "scan_unavailable", "package=$expectedPackage; reason=target_window_lookup_exception; error=${error.javaClass.simpleName}; no_screenshot=true")
            null
        }
        if (root == null) {
            // Android may briefly return a null active root while a window is
            // transitioning. Retry a few times instead of immediately treating
            // a transient gap as an unobservable sample.
            val attempt = (rootRetryCount[expectedPackage] ?: 0) + 1
            rootRetryCount[expectedPackage] = attempt
            if (attempt <= 3) {
                val retry = Runnable { pending.remove(expectedPackage); scan(service, expectedPackage) }
                pending.put(expectedPackage, retry)?.let { handler.removeCallbacks(it) }
                handler.postDelayed(retry, 140L)
            } else {
                rootRetryCount.remove(expectedPackage)
                // Preserve a fresh positive event signal even when Android does
                // not expose a retrievable root for a fullscreen SDK window.
                // Do not downgrade a known ad Activity to "not_observable".
                val eventSignal = recentEventSignals.remove(expectedPackage)
                    ?.takeIf { SystemClock.elapsedRealtime() - it.at <= 2500L }
                if (eventSignal?.state == "ad_visible") {
                    ClickNoorDiagnostics.recordAutomaticAdUiObservation(
                        service, expectedPackage, "ad_visible", eventSignal.confidence,
                        eventSignal.evidence + ";accessibility_root_unavailable_after_event", 0
                    )
                    ClickNoorDiagnostics.log(service, "ad_ui_auto", "ad_visible_event_only",
                        "package=$expectedPackage; confidence=${eventSignal.confidence}; evidence=${eventSignal.evidence}; rootUnavailable=true; no_screenshot=true")
                    ClickNoorAdSourceTracker.recordAdUiSignal(
                        service, expectedPackage, "ad_visible", eventSignal.confidence,
                        eventSignal.evidence, "", "", "", AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                    )
                } else {
                    ClickNoorDiagnostics.recordAutomaticAdUiObservation(
                        service, expectedPackage, "not_observable", "low",
                        "accessibility_root_null_after_retries", 0
                    )
                    ClickNoorDiagnostics.log(service, "ad_ui_auto", "scan_unavailable",
                        "package=$expectedPackage; reason=accessibility_root_null_after_retries; attempts=$attempt; no_screenshot=true")
                }
                updateFloatingStatus(service, expectedPackage)
            }
            return
        }
        lastScanAt[expectedPackage] = SystemClock.elapsedRealtime()
        try {
            val rootPackage = root.packageName?.toString().orEmpty()
            if (rootPackage.isNotBlank() && rootPackage != expectedPackage) {
                val attempt = (rootRetryCount[expectedPackage] ?: 0) + 1
                rootRetryCount[expectedPackage] = attempt
                if (attempt <= 2) {
                    val retry = Runnable { pending.remove(expectedPackage); scan(service, expectedPackage) }
                    pending.put(expectedPackage, retry)?.let { handler.removeCallbacks(it) }
                    handler.postDelayed(retry, 180L)
                } else {
                    rootRetryCount.remove(expectedPackage)
                    ClickNoorDiagnostics.recordAutomaticAdUiObservation(
                        service, expectedPackage, "not_observable", "low",
                        "active_window_package_mismatch_after_retries", 0
                    )
                    updateFloatingStatus(service, expectedPackage)
                    ClickNoorDiagnostics.log(service, "ad_ui_auto", "scan_unavailable",
                        "package=$expectedPackage; reason=active_window_package_mismatch_after_retries; actualPackage=$rootPackage; attempts=$attempt; no_screenshot=true")
                }
                return
            }
            rootRetryCount.remove(expectedPackage)

            val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
            queue.add(root to 0)
            var visited = 0
            var adContainer = false
            var adCreative = false
            var adOpportunity = false
            var visibleAdText = false
            var visibleNodeCount = 0
            var inaccessibleWebViewCount = 0
            val evidence = LinkedHashSet<String>()
            // Keep a privacy-safe tree fingerprint (class/resource IDs only).
            val treeHints = ArrayList<String>()

            while (queue.isNotEmpty() && visited < MAX_NODES) {
                val (node, depth) = queue.removeFirst()
                visited++
                try {
                    if (node.isVisibleToUser) {
                        val bounds = android.graphics.Rect()
                        node.getBoundsInScreen(bounds)
                        val hasArea = !bounds.isEmpty && bounds.width() > 1 && bounds.height() > 1
                        if (hasArea) {
                            visibleNodeCount++
                            val cls = node.className?.toString().orEmpty().lowercase()
                            val id = node.viewIdResourceName?.lowercase().orEmpty()
                            val text = node.text?.toString().orEmpty().lowercase()
                            val desc = node.contentDescription?.toString().orEmpty().lowercase()
                            val combined = "$text $desc"
                            if (treeHints.size < 24) {
                                val classHint = cls.substringAfterLast('.').take(36).ifBlank { "unknown" }
                                val idHint = id.substringAfterLast('/').take(42)
                                treeHints.add("d=" + depth + ":" + classHint +
                                    (if (idHint.isNotBlank()) "#" + idHint else "") +
                                    "[c=" + node.childCount + ",k=" + node.isClickable + "]")
                            }
                            if (cls.contains("webview") && node.childCount == 0) {
                                inaccessibleWebViewCount++
                                evidence.add("webview_accessibility_children=0")
                            }

                            val classMatch = adClassMarkers.any { cls.contains(it) }
                            val sdkClassMatch = adSdkClassMarkers.any { cls.contains(it) }
                            val idMatch = adIdMarkers.any { id.contains(it) }
                            val creativeIdMatch = adCreativeIdMarkers.any { id.contains(it) }
                            if (classMatch || sdkClassMatch || idMatch) {
                                adContainer = true
                                evidence.add(
                                    when {
                                        classMatch -> "class:${cls.take(64)}"
                                        sdkClassMatch -> "ad_sdk_class:${cls.take(80)}"
                                        creativeIdMatch -> "ad_creative_view_id:${id.take(100)}"
                                        else -> "viewId:${id.take(80)}"
                                    }
                                )
                            }
                            // A populated, explicitly ad-named iframe or
                            // advertisement card is stronger than a generic slot:
                            // classify it as visible ad UI with medium confidence.
                            if (creativeIdMatch && node.childCount > 0) {
                                adCreative = true
                                evidence.add("populated_ad_creative_view_id")
                            }

                            if (adTextMarkers.any { combined.contains(it) }) {
                                visibleAdText = true
                                adCreative = true
                                evidence.add("ad_label_marker")
                            }
                            if (opportunityMarkers.any { combined.contains(it) }) {
                                adOpportunity = true
                                evidence.add("rewarded_ad_action")
                            }
                            if ((classMatch || sdkClassMatch) &&
                                (node.childCount > 0 || text.isNotBlank() || desc.isNotBlank())) {
                                adCreative = true
                                evidence.add(if (sdkClassMatch) "populated_ad_sdk_view" else "populated_ad_view")
                            }
                        }
                    }
                    if (depth < MAX_DEPTH) {
                        val childCount = node.childCount.coerceAtMost(60)
                        for (i in 0 until childCount) {
                            val child = try { node.getChild(i) } catch (_: Exception) { null }
                            if (child != null) queue.add(child to (depth + 1))
                        }
                    }
                } catch (_: Exception) {
                    // A node can disappear while the app is rebuilding its UI.
                } finally {
                    if (node !== root) try { node.recycle() } catch (_: Exception) { }
                }
            }
            val traversalTruncated = queue.isNotEmpty()
            while (queue.isNotEmpty()) {
                try { queue.removeFirst().first.recycle() } catch (_: Exception) { }
            }

            // Merge a recent signal from the triggering Accessibility event.
            // Event text/resource IDs can be available even when the root tree is incomplete.
            val eventSignal = recentEventSignals.remove(expectedPackage)
                ?.takeIf { SystemClock.elapsedRealtime() - it.at <= 2500L }
            when (eventSignal?.state) {
                "ad_visible" -> {
                    adCreative = true
                    if (eventSignal.confidence == "high") visibleAdText = true
                    evidence.add(eventSignal.evidence)
                }
                "ad_slot_empty_or_unfilled" -> {
                    adContainer = true
                    evidence.add(eventSignal.evidence)
                }
                "rewarded_ad_action_available" -> {
                    adOpportunity = true
                    evidence.add(eventSignal.evidence)
                }
            }

            val state: String
            val confidence: String
            when {
                visibleAdText || adCreative -> {
                    state = "ad_visible"
                    confidence = if (visibleAdText) "high" else "medium"
                }
                adContainer -> {
                    state = "ad_slot_empty_or_unfilled"
                    confidence = "medium"
                }
                adOpportunity -> {
                    // An invitation/button to request a rewarded ad is not an ad impression.
                    state = "rewarded_ad_action_available"
                    confidence = "medium"
                }
                visibleNodeCount >= 20 && inaccessibleWebViewCount == 0 && !traversalTruncated -> {
                    // A completed, sufficiently populated accessibility traversal found
                    // no ad marker. This is a negative UI scan, not proof of ad absence.
                    state = "no_ad_marker_detected"
                    confidence = "low"
                    evidence.add("complete_accessibility_scan_no_ad_marker")
                }
                else -> {
                    state = "not_observable"
                    confidence = "low"
                }
            }

            if (state == "not_observable" && treeHints.isNotEmpty()) {
                evidence.add("tree_shape:" + treeHints.joinToString("|").take(700))
            }
            ClickNoorDiagnostics.recordAutomaticAdUiObservation(
                service, expectedPackage, state, confidence, evidence.joinToString(","), visited
            )
            if (state == "ad_visible" || state == "ad_slot_empty_or_unfilled") {
                ClickNoorAdSourceTracker.recordAdUiSignal(
                    service, expectedPackage, state, confidence,
                    evidence.joinToString(",").take(600), "", "", "",
                    AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                )
            }
            updateFloatingStatus(service, expectedPackage)
            scheduleRecurringScan(service, expectedPackage)
            val previous = lastState.put(expectedPackage, state)
            if (previous == state) return
            val transition = when {
                previous == "ad_visible" && state == "ad_slot_empty_or_unfilled" -> "ad_slot_empty_after_visible"
                previous == "ad_visible" && state == "not_observable" -> "previously_visible_now_not_detectable"
                else -> state
            }
            val detail = "package=$expectedPackage; state=$transition; confidence=$confidence; previous=${previous ?: "none"}; nodes=$visited; evidence=${evidence.joinToString(",").take(600)}; no_screenshot=true"
            ClickNoorDiagnostics.log(service, "ad_ui_auto", transition, detail)
        } catch (error: Exception) {
            ClickNoorDiagnostics.recordAutomaticAdUiObservation(
                service, expectedPackage, "not_observable", "low",
                "accessibility_scan_exception:${error.javaClass.simpleName}", 0
            )
            updateFloatingStatus(service, expectedPackage)
            ClickNoorDiagnostics.log(service, "ad_ui_auto", "scan_failed",
                "package=$expectedPackage; error=${error.javaClass.simpleName}; no_screenshot=true")
        } finally {
            try { root.recycle() } catch (_: Exception) { }
        }
    }
    private fun scheduleRecurringScan(service: AccessibilityService, packageName: String) {
        val prefs = service.getSharedPreferences("clicknoor_diagnostics", android.content.Context.MODE_PRIVATE)
        val raw = prefs.getString(ACTIVE_COMPARISON_KEY, null)
        val session = try { raw?.let { JSONObject(it) } } catch (_: Exception) { null }
        val comparisonActive = session?.optBoolean("active", false) == true
        if (comparisonActive && session?.optString("targetPackage") != packageName) return
        val filterRunning = service.getSharedPreferences("clicknoor_ai_learning", android.content.Context.MODE_PRIVATE)
            .getBoolean("clickNoorDnsVpnRunning", false)
        if (!filterRunning) return
        recurringScans.remove(packageName)?.let { handler.removeCallbacks(it) }
        val task = Runnable {
            recurringScans.remove(packageName)
            scan(service, packageName)
        }
        recurringScans[packageName] = task
        handler.postDelayed(task, 700L)
    }

    /** Shows progress above the tested app without taking focus or leaving it. */
    private fun updateFloatingStatus(service: AccessibilityService, packageName: String) {
        try {
            val status = ClickNoorDiagnostics.automaticAdComparisonUiStatus(service, packageName)
            // The floating panel is only for an explicitly active comparison.
            // Continuous post-filter scans remain independent and keep running.
            if (!status.optBoolean("active", false)) {
                removeFloatingStatus(packageName)
                return
            }
            val state = status.optString("status")
            if (state == "not_started") { removeFloatingStatus(packageName); return }
            val manager = service.getSystemService(android.content.Context.WINDOW_SERVICE) as WindowManager
            var panel = floatingOverlays[packageName] as? LinearLayout
            if (panel == null) {
                val density = service.resources.displayMetrics.density
                fun dp(value: Int) = (value * density).toInt()
                panel = LinearLayout(service).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    background = GradientDrawable().apply {
                        setColor(Color.rgb(24, 34, 48)); cornerRadius = dp(14).toFloat()
                        setStroke(dp(1), Color.rgb(78, 142, 190))
                    }
                    elevation = dp(10).toFloat()
                }
                val title = TextView(service).apply {
                    tag = "clicknoor_status_title"; textSize = 14f; setTextColor(Color.WHITE)
                    typeface = Typeface.DEFAULT_BOLD
                }
                val detail = TextView(service).apply {
                    tag = "clicknoor_status_detail"; textSize = 12f; setTextColor(Color.LTGRAY)
                    setPadding(0, dp(3), 0, dp(7))
                }
                val actions = LinearLayout(service).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
                val copy = Button(service).apply {
                    text = "نسخ التقرير الآن"; textSize = 12f; isAllCaps = false
                    setOnClickListener {
                        val current = ClickNoorDiagnostics.automaticAdComparisonUiStatus(service, packageName)
                        if (current.optString("status") == "confirmed" || current.optString("status") == "visible" || current.optString("status") == "completed_unconfirmed" || current.optString("status") == "checks_done_unconfirmed") {
                            val clipboard = service.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("ClickNoor diagnostics", ClickNoorDiagnostics.export(service)))
                            text = "تم نسخ التقرير"
                        } else {
                            text = "الفحص لم يكتمل"
                        }
                    }
                }
                val close = Button(service).apply {
                    text = "إخفاء"; textSize = 12f; isAllCaps = false
                    setOnClickListener { removeFloatingStatus(packageName) }
                }
                actions.addView(copy); actions.addView(close)
                panel.addView(title); panel.addView(detail); panel.addView(actions)
                val params = WindowManager.LayoutParams(
                    service.resources.displayMetrics.widthPixels - dp(24), WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    android.graphics.PixelFormat.TRANSLUCENT
                ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = dp(42) }
                manager.addView(panel, params)
                floatingOverlays[packageName] = panel
                floatingOverlayManagers[packageName] = manager
            }
            val title = panel.findViewWithTag<TextView>("clicknoor_status_title")
            val detail = panel.findViewWithTag<TextView>("clicknoor_status_detail")
            val appName = status.optString("appLabel").ifBlank { "التطبيق المختبَر" }
            when (state) {
                "confirmed" -> {
                    title.text = "✓ تم الفحص — لم يظهر الإعلان"
                    detail.text = "اكتمل التأكيد في $appName. انسخ التقرير الآن."
                    title.setTextColor(Color.rgb(120, 235, 170))
                }
                "visible" -> {
                    title.text = "⚠ تم الفحص — الإعلان ما زال ظاهرًا"
                    detail.text = "رُصد الإعلان بعد الحجب في $appName. انسخ التقرير لمعرفة النتيجة."
                    title.setTextColor(Color.rgb(255, 190, 110))
                }
                "not_observable" -> {
                    title.text = "الفحص متوقف مؤقتًا"
                    detail.text = "واجهة $appName غير قابلة للرصد. أظهر التطبيق على الشاشة لاستكمال الفحص."
                    title.setTextColor(Color.rgb(255, 210, 120))
                }
                "checks_done_verifying" -> {
                    title.text = "اكتملت فحوص الواجهة — جارٍ التحقق"
                    detail.text = "اكتملت الفحوص المتتالية. نتحقق الآن من الإنترنت وطلبات الحجب."
                    title.setTextColor(Color.WHITE)
                }
                "checks_done_unconfirmed" -> {
                    title.text = "اكتملت الفحوص — التأكيد غير مكتمل"
                    detail.text = "اكتملت الفحوص المطلوبة، لكن أدلة التأكيد غير كافية. انسخ التقرير الآن."
                    title.setTextColor(Color.rgb(255, 210, 120))
                }
                "completed_unconfirmed" -> {
                    title.text = "انتهى الفحص — التأكيد غير مكتمل"
                    detail.text = "لم تتوفر كل أدلة التأكيد. يمكنك نسخ التقرير لمعرفة السبب."
                    title.setTextColor(Color.rgb(255, 210, 120))
                }
                "before_phase" -> {
                    title.text = "فحص ما قبل الحجب جارٍ"
                    detail.text = "اترك $appName مفتوحًا حتى يتم تسجيل خط الأساس."
                    title.setTextColor(Color.WHITE)
                }
                else -> {
                    title.text = "فحص ما بعد الحجب جارٍ"
                    detail.text = "التقدم: ${status.optInt("count")}/5 فحوص متتالية — اترك التطبيق مفتوحًا."
                    title.setTextColor(Color.WHITE)
                }
            }
        } catch (_: Exception) { }
    }

    private fun removeFloatingStatus(packageName: String) {
        val view = floatingOverlays.remove(packageName) ?: return
        val manager = floatingOverlayManagers.remove(packageName) ?: return
        try { manager.removeView(view) } catch (_: Exception) { }
    }

}
