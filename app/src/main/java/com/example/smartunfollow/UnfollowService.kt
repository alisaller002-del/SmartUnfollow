package com.example.smartunfollow

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.*
import kotlin.coroutines.resume
import kotlin.random.Random

class UnfollowService : AccessibilityService() {

    companion object {
        @Volatile var running = false
        @Volatile var followMode = false
        @Volatile var liteTarget = false
        @Volatile var unfollowed = 0
        @Volatile var followed = 0
        @Volatile var skipped = 0
        @Volatile var maxActions = 50
        @Volatile var statusText = "Idle"
        @Volatile var minDelayMs = 200L
        @Volatile var maxDelayMs = 300L
        @Volatile var autoScroll = true
        @Volatile var scrollDelayMin = 600L
        @Volatile var scrollDelayMax = 900L
        @Volatile var swipeMs = 300L
        @Volatile var speedLevel = 2
        var onSpeedChanged: (() -> Unit)? = null

        fun applySpeed(level: Int) {
            speedLevel = level.coerceIn(0, 3)
            when (speedLevel) {
                0 -> { minDelayMs = 800L; maxDelayMs = 1300L }
                1 -> { minDelayMs = 400L; maxDelayMs = 700L }
                2 -> { minDelayMs = 200L; maxDelayMs = 300L }
                else -> { minDelayMs = 120L; maxDelayMs = 180L }
            }
            onSpeedChanged?.invoke()
        }

        fun speedName() = arrayOf("Slow", "Normal", "Fast", "Turbo")[speedLevel]
    }

    private val officialPackages = setOf(
        "com.zhiliaoapp.musically",
        "com.ss.android.ugc.trill"
    )
    private val litePackages = setOf(
        "com.zhiliaoapp.musically.go",
        "com.ss.android.ugc.aweme.lite"
    )
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val seenFriends = HashSet<String>()
    private val tappedRows = HashSet<String>()
    private var lastSig = 0
    private var sameCount = 0

    private var wm: WindowManager? = null
    private var panel: LinearLayout? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun bg(color: String, r: Int) = GradientDrawable().apply {
        setColor(Color.parseColor(color))
        cornerRadius = dp(r).toFloat()
    }

    private fun isAllowedPackage(pkg: String?): Boolean {
        if (pkg == null) return false
        if (liteTarget) {
            if (pkg in litePackages) return true
            val p = pkg.lowercase()
            return pkg !in officialPackages &&
                (p.contains("musically") || p.contains("tiktok") || p.contains("aweme"))
        }
        return pkg in officialPackages
    }

    private fun pbtn(label: String, color: String, onClick: (Button) -> Unit) = Button(this).apply {
        text = label
        setTextColor(Color.WHITE)
        textSize = 12f
        isAllCaps = false
        background = bg(color, 10)
        minHeight = 0
        minimumHeight = 0
        setPadding(dp(8), dp(6), dp(8), dp(6))
        layoutParams = LinearLayout.LayoutParams(
            dp(104), LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(4) }
        setOnClickListener { onClick(this) }
    }

    private fun showPanel() {
        if (panel != null) return
        val manager = getSystemService(WINDOW_SERVICE) as WindowManager
        wm = manager

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = bg("#E6101820", 16)
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(2)
            y = dp(220)
        }

        // Title = drag handle
        val title = TextView(this).apply {
            text = "ALI TRUSTED SALLER\n(khencho)"
            setTextColor(Color.WHITE)
            textSize = 10f
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(4))
            setShadowLayer(12f, 0f, 0f, Color.parseColor("#4FC3F7"))
        }
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        title.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x
                    startY = lp.y
                    touchX = e.rawX
                    touchY = e.rawY
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = startX + (e.rawX - touchX).toInt()
                    lp.y = startY + (e.rawY - touchY).toInt()
                    try { manager.updateViewLayout(box, lp) } catch (_: Exception) {}
                }
            }
            true
        }

        val counter = TextView(this).apply {
            setTextColor(Color.parseColor("#4FC3F7"))
            textSize = 12f
            gravity = Gravity.CENTER
        }
        val statusView = TextView(this).apply {
            setTextColor(Color.parseColor("#FFD54F"))
            textSize = 9f
            gravity = Gravity.CENTER
            maxLines = 4
            layoutParams = LinearLayout.LayoutParams(
                dp(104), LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val speedLabel = TextView(this).apply {
            setTextColor(Color.parseColor("#8FA3B8"))
            textSize = 11f
            gravity = Gravity.CENTER
        }
        onSpeedChanged = { speedLabel.text = "Speed: " + speedName() }
        speedLabel.text = "Speed: " + speedName()

        val modeBtn = pbtn(
            if (followMode) "MODE: FOLLOW" else "MODE: UNFOLLOW", "#37474F"
        ) { b ->
            followMode = !followMode
            b.text = if (followMode) "MODE: FOLLOW" else "MODE: UNFOLLOW"
        }
        val appBtn = pbtn(
            if (liteTarget) "APP: TIKTOK LITE" else "APP: TIKTOK", "#37474F"
        ) { b ->
            liteTarget = !liteTarget
            b.text = if (liteTarget) "APP: TIKTOK LITE" else "APP: TIKTOK"
        }

        body.addView(counter)
        body.addView(statusView)
        body.addView(pbtn("START", "#2E7D32") {
            if (maxActions <= 0) maxActions = 50
            unfollowed = 0
            followed = 0
            skipped = 0
            tappedRows.clear()
            running = true
            statusText = "Started"
        })
        body.addView(pbtn("STOP", "#C62828") {
            running = false
            statusText = "Stopped"
        })
        body.addView(modeBtn)
        body.addView(appBtn)
        body.addView(speedLabel)
        val sRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        sRow.addView(pbtn("–", "#3949AB") { applySpeed(speedLevel - 1) }.apply {
            layoutParams = LinearLayout.LayoutParams(dp(50), LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(4); marginEnd = dp(4) }
        })
        sRow.addView(pbtn("+", "#3949AB") { applySpeed(speedLevel + 1) }.apply {
            layoutParams = LinearLayout.LayoutParams(dp(50), LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(4) }
        })
        body.addView(sRow)

        val toggle = pbtn("Chhota / Bada", "#2A3B4F") { _ ->
            body.visibility = if (body.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        box.addView(title)
        box.addView(toggle)
        box.addView(body)

        manager.addView(box, lp)
        panel = box

        scope.launch {
            while (isActive) {
                val n = if (followMode) followed else unfollowed
                counter.text = (if (followMode) "Followed: " else "Unfollowed: ") + n
                statusView.text = statusText
                delay(500)
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        statusText = "Service ON"
        try { showPanel() } catch (e: Exception) { statusText = "Panel error: " + e.message }
        scope.launch {
            while (isActive) {
                if (!running) {
                    delay(300)
                    continue
                }
                try {
                    step()
                } catch (e: Exception) {
                    statusText = "Error: " + e.message
                    delay(1000)
                }
            }
        }
    }

    private suspend fun step() {
        val root = rootInActiveWindow
        val pkg = root?.packageName?.toString()
        if (root == null || !isAllowedPackage(pkg)) {
            statusText = "Pkg: " + (pkg ?: "null") + (if (liteTarget) " (Lite mode)" else " (TikTok mode)")
            delay(800)
            return
        }

        val targets = ArrayList<AccessibilityNodeInfo>()
        val friends = ArrayList<AccessibilityNodeInfo>()
        val sb = StringBuilder()
        collect(root, targets, friends, sb, followMode)
        val sig = sb.toString().hashCode()

        if (!followMode) {
            for (f in friends) {
                val r = Rect()
                f.getBoundsInScreen(r)
                if (seenFriends.add(r.toShortString())) skipped++
            }
        }

        if (targets.isEmpty()) {
            if (followMode && liteTarget) {
                coordFollow(root)
                if (!running) return
            } else {
                statusText = "Button nahi mila"
            }
        }

        for (target in targets) {
            if (!running) return
            val done = if (followMode) followed else unfollowed
            if (done >= maxActions) {
                running = false
                statusText = "Limit poori ho gayi"
                return
            }
            val clickable = clickableParent(target) ?: continue
            if (clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                if (followMode) followed++ else unfollowed++
                statusText = if (followMode) "Following..." else "Unfollowing..."
                delay(Random.nextLong(minDelayMs, maxDelayMs + 1))
            }
        }
        if (!running) return

        if (!autoScroll) {
            statusText = "Auto Scroll OFF: khud scroll karo"
            delay(800)
            return
        }

        var ok = swipe()
        if (!ok) {
            ok = findScrollable(rootInActiveWindow)
                ?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) ?: false
        }
        seenFriends.clear()

        if (sig == lastSig) sameCount++ else { sameCount = 0; lastSig = sig }
        if (sameCount >= 3 || (!ok && sameCount >= 1)) {
            running = false
            statusText = "List khatam"
            return
        }
        delay(Random.nextLong(scrollDelayMin, scrollDelayMax + 1))
    }

    // Lite: button text nahi milta, is liye row ke right side par tap.
    // Jis row mein Following / Friends / Requested likha ho use chhod deta hai.
    private suspend fun coordFollow(root: AccessibilityNodeInfo) {
        val list = findBestList(root)
        if (list == null) {
            statusText = "Lite: list nahi mili"
            return
        }
        val dm = resources.displayMetrics
        var n = 0
        for (i in 0 until list.childCount) {
            if (!running) return
            val row = list.getChild(i) ?: continue
            val r = Rect()
            row.getBoundsInScreen(r)
            if (r.height() < dp(40)) continue
            if (r.top < dm.heightPixels * 0.16f || r.bottom > dm.heightPixels * 0.95f) continue
            val rb = StringBuilder()
            rowText(row, rb)
            val txt = rb.toString()
            if (txt.contains("Following", true) ||
                txt.contains("Friends", true) ||
                txt.contains("Requested", true)) {
                tappedRows.add(txt)
                continue
            }
            val key = if (txt.isEmpty()) r.toShortString() else txt
            if (!tappedRows.add(key)) continue
            if (followed >= maxActions) {
                running = false
                statusText = "Limit poori ho gayi"
                return
            }
            if (tap(dm.widthPixels * 0.84f, r.centerY().toFloat())) {
                followed++
                n++
                statusText = "Following (Lite)..."
                delay(Random.nextLong(minDelayMs, maxDelayMs + 1))
            }
        }
        if (n == 0) statusText = "Lite: nayi rows nahi, scroll"
    }

    private fun rowText(node: AccessibilityNodeInfo?, sb: StringBuilder) {
        if (node == null) return
        val t = node.text?.toString()
        if (!t.isNullOrBlank()) sb.append(t).append('|')
        val d = node.contentDescription?.toString()
        if (!d.isNullOrBlank()) sb.append(d).append('|')
        for (i in 0 until node.childCount) rowText(node.getChild(i), sb)
    }

    private fun findBestList(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        fun walk(n: AccessibilityNodeInfo?) {
            if (n == null) return
            if (n.isScrollable && n.childCount >= 3) {
                if (best == null || n.childCount > best!!.childCount) best = n
            }
            for (i in 0 until n.childCount) walk(n.getChild(i))
        }
        walk(root)
        return best
    }

    private suspend fun tap(x: Float, y: Float): Boolean = suspendCancellableCoroutine { cont ->
        val path = Path().apply { moveTo(x, y) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        val sent = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(d: GestureDescription?) {
                if (cont.isActive) cont.resume(true)
            }
            override fun onCancelled(d: GestureDescription?) {
                if (cont.isActive) cont.resume(false)
            }
        }, null)
        if (!sent && cont.isActive) cont.resume(false)
    }

    private suspend fun swipe(): Boolean = suspendCancellableCoroutine { cont ->
        val dm = resources.displayMetrics
        val x = dm.widthPixels / 2f
        val path = Path().apply {
            moveTo(x, dm.heightPixels * 0.75f)
            lineTo(x, dm.heightPixels * 0.35f)
        }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, swipeMs))
            .build()
        val sent = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(d: GestureDescription?) {
                if (cont.isActive) cont.resume(true)
            }
            override fun onCancelled(d: GestureDescription?) {
                if (cont.isActive) cont.resume(false)
            }
        }, null)
        if (!sent && cont.isActive) cont.resume(false)
    }

    private fun collect(
        node: AccessibilityNodeInfo?,
        targets: MutableList<AccessibilityNodeInfo>,
        friends: MutableList<AccessibilityNodeInfo>,
        sb: StringBuilder,
        follow: Boolean
    ) {
        if (node == null) return
        val t = (node.text?.toString() ?: node.contentDescription?.toString())?.trim()
        if (t != null && t.isNotEmpty()) {
            val isFollowBtn = t.equals("Follow", true) || t.equals("Follow back", true)
            val isFollowing = t.equals("Following", true)
            val isFriends = t.equals("Friends", true)
            if (follow) {
                if (isFollowBtn) targets.add(node)
                else if (!isFollowing && !isFriends) sb.append(t).append('|')
            } else {
                if (isFollowing) targets.add(node)
                else if (isFriends) friends.add(node)
                else if (!isFollowBtn) sb.append(t).append('|')
            }
        }
        for (i in 0 until node.childCount) collect(node.getChild(i), targets, friends, sb, follow)
    }

    private fun clickableParent(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var n: AccessibilityNodeInfo? = node
        var depth = 0
        while (n != null && depth < 4) {
            if (n.isClickable) return n
            n = n.parent
            depth++
        }
        return null
    }

    private fun findScrollable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isScrollable) return node
        for (i in 0 until node.childCount) {
            val r = findScrollable(node.getChild(i))
            if (r != null) return r
        }
        return null
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        onSpeedChanged = null
        try { panel?.let { wm?.removeView(it) } } catch (_: Exception) {}
        panel = null
        scope.cancel()
    }
}
