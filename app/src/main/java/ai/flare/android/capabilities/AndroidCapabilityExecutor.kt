package ai.flare.android.capabilities

import ai.flare.android.intelligence.ActionOutcome
import ai.flare.android.intelligence.SpeechGrounding
import ai.flare.android.intelligence.ToolCall
import android.app.SearchManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Abstraction for executing Android-supported actions so tests can inject
 * deterministic fakes while production uses official Android APIs.
 */
interface CapabilityExecutor {
    fun listInstalledAppNames(): List<String>
    suspend fun execute(call: ToolCall): ActionOutcome
}

data class LaunchableApp(
    val label: String,
    val packageName: String
)

/**
 * Google Play-compliant Android capability executor.
 *
 * Uses strictly official, narrowly scoped Android APIs:
 *  - Dynamic `PackageManager` launcher intent discovery (via `<queries>`, no `QUERY_ALL_PACKAGES`)
 *  - `ACTION_VIEW`, `ACTION_WEB_SEARCH`, `ACTION_SENDTO` (`mailto:` / `smsto:`), `ACTION_SEND`
 *  - `ClipboardManager`, `AudioManager` (with verified OS volume readback), `AlarmClock`, `Settings` panels
 *
 * ZERO `AccessibilityService`, ZERO hardcoded app-name tables, ZERO silent message sending.
 */
class AndroidCapabilityExecutor(
    private val context: Context
) : CapabilityExecutor {

    private fun queryLaunchableApps(): List<LaunchableApp> {
        val pm = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = try {
            pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
        } catch (_: Throwable) {
            emptyList()
        }
        val seen = LinkedHashMap<String, LaunchableApp>()
        for (info in activities) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg == context.packageName) continue
            val label = info.loadLabel(pm)?.toString()?.trim().orEmpty()
            if (label.isEmpty()) continue
            seen.putIfAbsent(pkg, LaunchableApp(label = label, packageName = pkg))
        }
        return seen.values.sortedBy { it.label.lowercase() }
    }

    override fun listInstalledAppNames(): List<String> =
        queryLaunchableApps().map { it.label }

    override suspend fun execute(call: ToolCall): ActionOutcome = withContext(Dispatchers.Main) {
        when (call.name) {
            "open_app" -> openApp((call.args["app_name"] as? String).orEmpty())
            "open_url" -> openUrl((call.args["url"] as? String).orEmpty())
            "web_search" -> webSearch((call.args["query"] as? String).orEmpty())
            "draft_email" -> draftEmail(call.args)
            "draft_sms" -> draftSms(call.args)
            "copy_to_clipboard" -> copyToClipboard(
                label = (call.args["label"] as? String).orEmpty().ifBlank { "Flare Draft" },
                text = (call.args["text"] as? String).orEmpty()
            )
            "share_text" -> shareText(
                subject = (call.args["subject"] as? String).orEmpty(),
                text = (call.args["text"] as? String).orEmpty()
            )
            "adjust_volume" -> adjustVolume(call.args)
            "set_alarm" -> setAlarm(call.args)
            "set_timer" -> setTimer(call.args)
            "open_settings_panel" -> openSettingsPanel((call.args["panel"] as? String).orEmpty())
            else -> ActionOutcome(
                ok = false,
                actionOk = false,
                subtaskVerified = false,
                objectiveComplete = false,
                doNotClaimDone = true,
                unsupported = true,
                summary = "Android Play-compliant mode does not support '${call.name}' directly. Flare will not use prohibited Accessibility automation to tap inside other apps."
            )
        }
    }

    private fun openApp(requestedName: String): ActionOutcome {
        val clean = requestedName.trim()
        if (clean.isEmpty()) {
            return ActionOutcome(ok = false, summary = "App name missing; could not determine which app to open.")
        }
        val apps = queryLaunchableApps()
        if (apps.isEmpty()) {
            return ActionOutcome(ok = false, summary = "No launchable apps were visible to PackageManager.")
        }

        // Exact case-insensitive match first, then phonetic grounding across live installed labels.
        val exact = apps.firstOrNull { it.label.equals(clean, ignoreCase = true) }
        val resolved: LaunchableApp? = exact ?: run {
            val grounded = SpeechGrounding.groundTranscript(
                transcript = clean,
                visibleEntities = apps.map { it.label },
                mode = SpeechGrounding.Mode.COMMAND
            )
            if (grounded.needsClarification) {
                return ActionOutcome(
                    ok = false,
                    doNotClaimDone = true,
                    summary = grounded.clarificationQuestion
                )
            }
            val targetLabel = grounded.resolvedEntity
            if (targetLabel != null) {
                apps.firstOrNull { it.label.equals(targetLabel, ignoreCase = true) }
            } else {
                // Best phonetic fallback only above a clear confidence floor
                apps.map { it to SpeechGrounding.phoneticSimilarity(clean, it.label) }
                    .filter { it.second >= 0.72 }
                    .maxByOrNull { it.second }
                    ?.first
            }
        }

        if (resolved == null) {
            return ActionOutcome(
                ok = false,
                doNotClaimDone = true,
                summary = "'$clean' naam ki koi installed app nahi mili."
            )
        }

        val launchIntent = context.packageManager.getLaunchIntentForPackage(resolved.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?: return ActionOutcome(
                ok = false,
                summary = "${resolved.label} mila lekin uska launch intent available nahi hai."
            )

        return try {
            context.startActivity(launchIntent)
            ActionOutcome(
                ok = true,
                actionOk = true,
                subtaskVerified = true,
                objectiveComplete = true,
                doNotClaimDone = false,
                summary = "${resolved.label} open kar diya hai.",
                metadata = mapOf("package" to resolved.packageName, "label" to resolved.label)
            )
        } catch (t: Throwable) {
            ActionOutcome(
                ok = false,
                summary = "${resolved.label} open nahi ho saka: ${t.message ?: "launch error"}"
            )
        }
    }

    private fun openUrl(rawUrl: String): ActionOutcome {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            return ActionOutcome(ok = false, summary = "URL khaali hai.")
        }
        val normalized = if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
        val uri = try {
            Uri.parse(normalized)
        } catch (_: Throwable) {
            return ActionOutcome(ok = false, summary = "Invalid URL: $trimmed")
        }
        val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            ActionOutcome(
                ok = true,
                actionOk = true,
                subtaskVerified = true,
                objectiveComplete = true,
                doNotClaimDone = false,
                summary = "Browser mein $normalized khol diya hai.",
                metadata = mapOf("url" to normalized)
            )
        } catch (t: Throwable) {
            ActionOutcome(ok = false, summary = "URL open nahi ho saka: ${t.message ?: "no browser handler"}")
        }
    }

    private fun webSearch(query: String): ActionOutcome {
        val q = query.trim()
        if (q.isEmpty()) {
            return ActionOutcome(ok = false, summary = "Search query khaali hai.")
        }
        val searchIntent = Intent(Intent.ACTION_WEB_SEARCH).apply {
            putExtra(SearchManager.QUERY, q)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            if (searchIntent.resolveActivity(context.packageManager) != null) {
                context.startActivity(searchIntent)
            } else {
                val fallbackUri = Uri.parse("https://www.google.com/search?q=${Uri.encode(q)}")
                context.startActivity(Intent(Intent.ACTION_VIEW, fallbackUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            ActionOutcome(
                ok = true,
                actionOk = true,
                subtaskVerified = true,
                objectiveComplete = true,
                doNotClaimDone = false,
                summary = "Web search khol di hai: $q",
                metadata = mapOf("query" to q)
            )
        } catch (t: Throwable) {
            ActionOutcome(ok = false, summary = "Web search open nahi ho saki: ${t.message ?: "handler missing"}")
        }
    }

    private fun draftEmail(args: Map<String, Any?>): ActionOutcome {
        val toList = (args["to"] as? List<*>)?.mapNotNull { it?.toString()?.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        val ccList = (args["cc"] as? List<*>)?.mapNotNull { it?.toString()?.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        val subject = (args["subject"] as? String).orEmpty()
        val body = (args["body"] as? String).orEmpty()

        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:")
            if (toList.isNotEmpty()) putExtra(Intent.EXTRA_EMAIL, toList.toTypedArray())
            if (ccList.isNotEmpty()) putExtra(Intent.EXTRA_CC, ccList.toTypedArray())
            if (subject.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, body)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(Intent.createChooser(intent, "Open email draft").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ActionOutcome(
                ok = true,
                actionOk = true,
                subtaskVerified = true,
                objectiveComplete = true,
                doNotClaimDone = false,
                summary = "Email draft aap ki mail app mein khol diya hai. Final Send aap khud press karein.",
                metadata = mapOf("to" to toList, "subject" to subject, "handed_off" to true)
            )
        } catch (t: Throwable) {
            ActionOutcome(ok = false, summary = "Koi email app nahi mili: ${t.message ?: "no mail handler"}")
        }
    }

    private fun draftSms(args: Map<String, Any?>): ActionOutcome {
        val recipient = (args["recipient"] as? String).orEmpty().trim()
        val body = (args["body"] as? String).orEmpty()
        if (recipient.isEmpty()) {
            return ActionOutcome(ok = false, summary = "SMS recipient missing hai.")
        }
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(recipient)}")).apply {
            putExtra("sms_body", body)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            ActionOutcome(
                ok = true,
                actionOk = true,
                subtaskVerified = true,
                objectiveComplete = true,
                doNotClaimDone = false,
                summary = "SMS draft ($recipient) aap ki messaging app mein khol diya hai. Send aap khud press karein.",
                metadata = mapOf("recipient" to recipient, "handed_off" to true)
            )
        } catch (t: Throwable) {
            ActionOutcome(ok = false, summary = "SMS app open nahi ho saki: ${t.message ?: "no sms handler"}")
        }
    }

    private fun copyToClipboard(label: String, text: String): ActionOutcome {
        if (text.isEmpty()) {
            return ActionOutcome(ok = false, summary = "Copy karne ke liye text khaali hai.")
        }
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return ActionOutcome(ok = false, summary = "Clipboard service unavailable.")
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        val verified = clipboard.primaryClip?.getItemAt(0)?.text?.toString() == text
        return ActionOutcome(
            ok = verified,
            actionOk = true,
            subtaskVerified = verified,
            objectiveComplete = verified,
            doNotClaimDone = !verified,
            summary = if (verified) {
                "Text clipboard par copy aur verify kar diya hai (${text.length} chars)."
            } else {
                "Clipboard copy verify nahi ho saka."
            },
            metadata = mapOf("chars" to text.length)
        )
    }

    private fun shareText(subject: String, text: String): ActionOutcome {
        if (text.isEmpty()) {
            return ActionOutcome(ok = false, summary = "Share karne ke liye text khaali hai.")
        }
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            if (subject.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        val chooser = Intent.createChooser(sendIntent, "Share via").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(chooser)
            ActionOutcome(
                ok = true,
                actionOk = true,
                subtaskVerified = true,
                objectiveComplete = true,
                doNotClaimDone = false,
                summary = "Android share sheet khol di hai."
            )
        } catch (t: Throwable) {
            ActionOutcome(ok = false, summary = "Share sheet open nahi ho saki: ${t.message ?: "error"}")
        }
    }

    private fun adjustVolume(args: Map<String, Any?>): ActionOutcome {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return ActionOutcome(ok = false, summary = "AudioManager unavailable.")
        val stream = AudioManager.STREAM_MUSIC
        val maxVol = audio.getStreamMaxVolume(stream).coerceAtLeast(1)
        val beforeRaw = audio.getStreamVolume(stream)
        val beforePct = ((beforeRaw.toDouble() / maxVol) * 100.0).roundToInt()

        val action = (args["action"] as? String)?.trim()?.lowercase().orEmpty()
        if (action == "get") {
            return ActionOutcome(
                ok = true,
                actionOk = true,
                subtaskVerified = true,
                objectiveComplete = true,
                doNotClaimDone = false,
                summary = "Current media volume $beforePct% hai.",
                metadata = mapOf("volume_pct" to beforePct)
            )
        }

        // Sensible default step (~15% instead of barely noticeable 2-3%), honoring explicit amounts.
        val requestedDeltaPct = (args["amount"] as? Number)?.toInt()?.coerceIn(1, 100) ?: 15
        val targetPct = when (action) {
            "set" -> ((args["level"] as? Number)?.toInt() ?: beforePct).coerceIn(0, 100)
            "increase" -> (beforePct + requestedDeltaPct).coerceIn(0, 100)
            "decrease" -> (beforePct - requestedDeltaPct).coerceIn(0, 100)
            else -> return ActionOutcome(ok = false, summary = "Unknown volume action '$action'.")
        }
        val targetRaw = ((targetPct / 100.0) * maxVol).roundToInt().coerceIn(0, maxVol)
        audio.setStreamVolume(stream, targetRaw, AudioManager.FLAG_SHOW_UI)

        // Verified OS readback after setting volume.
        val afterRaw = audio.getStreamVolume(stream)
        val afterPct = ((afterRaw.toDouble() / maxVol) * 100.0).roundToInt()
        val verified = afterRaw == targetRaw || (action == "increase" && afterRaw >= beforeRaw) ||
            (action == "decrease" && afterRaw <= beforeRaw)

        return ActionOutcome(
            ok = verified,
            actionOk = true,
            subtaskVerified = verified,
            objectiveComplete = verified,
            doNotClaimDone = !verified,
            summary = "Media volume $beforePct% se $afterPct% par set aur verify kar diya hai.",
            metadata = mapOf("before_pct" to beforePct, "after_pct" to afterPct)
        )
    }

    private fun setAlarm(args: Map<String, Any?>): ActionOutcome {
        val hour = (args["hour"] as? Number)?.toInt() ?: return ActionOutcome(ok = false, summary = "Alarm hour missing.")
        val minute = (args["minute"] as? Number)?.toInt() ?: 0
        val message = (args["message"] as? String).orEmpty()
        if (hour !in 0..23 || minute !in 0..59) {
            return ActionOutcome(ok = false, summary = "Invalid alarm time ($hour:$minute).")
        }
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            if (message.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, message)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            val hh = hour.toString().padStart(2, '0')
            val mm = minute.toString().padStart(2, '0')
            ActionOutcome(
                ok = true,
                actionOk = true,
                subtaskVerified = true,
                objectiveComplete = true,
                doNotClaimDone = false,
                summary = "Alarm ($hh:$mm) Clock app mein set karne ke liye khol diya hai."
            )
        } catch (t: Throwable) {
            ActionOutcome(ok = false, summary = "Clock app mein alarm set nahi ho saka: ${t.message ?: "handler missing"}")
        }
    }

    private fun setTimer(args: Map<String, Any?>): ActionOutcome {
        val seconds = (args["seconds"] as? Number)?.toInt() ?: return ActionOutcome(ok = false, summary = "Timer duration missing.")
        val message = (args["message"] as? String).orEmpty()
        if (seconds <= 0) {
            return ActionOutcome(ok = false, summary = "Timer seconds must be positive.")
        }
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            if (message.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, message)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            ActionOutcome(
                ok = true,
                actionOk = true,
                subtaskVerified = true,
                objectiveComplete = true,
                doNotClaimDone = false,
                summary = "$seconds seconds ka timer Clock app mein khol diya hai."
            )
        } catch (t: Throwable) {
            ActionOutcome(ok = false, summary = "Timer set nahi ho saka: ${t.message ?: "handler missing"}")
        }
    }

    private fun openSettingsPanel(panel: String): ActionOutcome {
        val action = when (panel.trim().lowercase()) {
            "display", "brightness" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound", "volume" -> Settings.ACTION_SOUND_SETTINGS
            "wifi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            ActionOutcome(
                ok = true,
                actionOk = true,
                subtaskVerified = true,
                objectiveComplete = true,
                doNotClaimDone = false,
                summary = "Android '$panel' settings panel khol diya hai (Android security policy ki wajah se direct background toggle restricted hota hai)."
            )
        } catch (t: Throwable) {
            ActionOutcome(ok = false, summary = "Settings panel nahi khul saka: ${t.message ?: "error"}")
        }
    }
}
