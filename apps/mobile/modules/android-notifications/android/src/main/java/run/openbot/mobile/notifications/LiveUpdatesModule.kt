package run.openbot.mobile.notifications

import android.content.Context
import expo.modules.kotlin.exception.Exceptions
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import org.json.JSONObject

class LiveUpdatesModule : Module() {
  private val context: Context
    get() = appContext.reactContext ?: throw Exceptions.ReactContextLost()

  override fun definition() = ModuleDefinition {
    Name("OpenBotLiveUpdates")

    Events("onVoiceCallCommand")

    OnCreate {
      LiveUpdates.voiceCallCommands = { command, callId ->
        sendEvent("onVoiceCallCommand", mapOf("command" to command, "callId" to callId))
      }
      appContext.reactContext?.let { LiveUpdates.syncCutoutOverlay(it) }
    }

    OnDestroy {
      LiveUpdates.voiceCallCommands = null
    }

    Function("setChannelName") { name: String ->
      LiveUpdates.setChannelName(context, name)
    }

    Function("showAgent") { props: String, staleAt: Double? ->
      LiveUpdates.showAgent(context, props, staleAt?.toLong()).toDouble()
    }

    Function("updateAgent") { props: String, staleAt: Double? ->
      LiveUpdates.updateAgent(context, props, staleAt?.toLong())
    }

    Function("agentStartedAt") {
      LiveUpdates.agentStartedAt(context)?.toDouble()
    }

    Function("agentShown") {
      LiveUpdates.agentShown(context)
    }

    Function("agentEndedByHost") {
      LiveUpdates.agentEndedByHost(context)
    }

    Function("endAgent") {
      LiveUpdates.endAgent(context)
    }

    Function("showVoiceCall") { props: String, staleAt: Double?, mute: String, unmute: String, end: String ->
      LiveUpdates.showVoiceCall(context, props, staleAt?.toLong(), VoiceCallLabels(mute, unmute, end))
    }

    Function("endVoiceCall") {
      LiveUpdates.endVoiceCall(context)
    }

    Function("syncCutoutOverlay") {
      LiveUpdates.syncCutoutOverlay(context)
    }

    Function("setCutoutOverlayStrings") { values: String ->
      LiveUpdates.setCutoutOverlayStrings(context, values)
    }

    Function("setCutoutOverlayEnabled") { enabled: Boolean ->
      LiveUpdates.setCutoutOverlayEnabled(context, enabled)
    }

    Function("cutoutOverlayEnabled") {
      LiveUpdates.cutoutOverlayEnabled(context)
    }

    Function("cutoutOverlayAppearance") {
      val appearance = LiveUpdates.cutoutOverlayAppearance(context)
      JSONObject()
        .put("widthPercent", appearance.widthPercent)
        .put("heightPercent", appearance.heightPercent)
        .toString()
    }

    Function("setCutoutOverlayAppearance") { widthPercent: Int, heightPercent: Int ->
      LiveUpdates.setCutoutOverlayAppearance(context, widthPercent, heightPercent)
    }

    Function("cutoutOverlayLockScreen") {
      LiveUpdates.cutoutOverlayLockScreen(context)
    }

    Function("setCutoutOverlayLockScreen") { style: String ->
      LiveUpdates.setCutoutOverlayLockScreen(context, style)
    }

    Function("setCutoutOverlayForeground") { active: Boolean ->
      LiveUpdates.setCutoutOverlayForeground(context, active)
    }

    Function("canDrawCutoutOverlay") {
      LiveUpdates.canDrawCutoutOverlay(context)
    }

    Function("openCutoutOverlaySettings") {
      LiveUpdates.openCutoutOverlaySettings(context)
    }
  }
}
