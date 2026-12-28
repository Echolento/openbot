package run.openbot.displaycutout

import android.os.Build
import expo.modules.kotlin.Promise
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition

private data class PixelRect(val x: Double, val y: Double, val width: Double, val height: Double)

private fun PixelRect.toMap(): Map<String, Double> =
  mapOf("x" to x, "y" to y, "width" to width, "height" to height)

/**
 * Reads the physical camera cutout of the current window. The rect stays in window pixels so
 * JavaScript can match it to React Native's layout density. Returns null when the platform has no
 * cutout API, the window has no cutout, or the window is not attached yet.
 */
class DisplayCutoutModule : Module() {
  override fun definition() = ModuleDefinition {
    Name("OpenBotDisplayCutout")

    AsyncFunction("getCutoutBounds") { promise: Promise ->
      val activity = appContext.currentActivity
      val view = activity?.window?.decorView
      if (activity == null || view == null || !view.isAttachedToWindow) {
        promise.resolve(null)
        return@AsyncFunction
      }
      if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
        promise.resolve(null)
        return@AsyncFunction
      }
      view.post {
        try {
          val cutout = view.rootWindowInsets?.displayCutout
          val rect = cutout?.boundingRects?.maxByOrNull { it.width().toLong() * it.height().toLong() }
          if (rect == null || rect.isEmpty) {
            promise.resolve(null)
            return@post
          }
          promise.resolve(
            PixelRect(
              rect.left.toDouble(),
              rect.top.toDouble(),
              rect.width().toDouble(),
              rect.height().toDouble(),
            ).toMap(),
          )
        } catch (_: Exception) {
          promise.resolve(null)
        }
      }
    }
  }
}
