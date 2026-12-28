import { requireOptionalNativeModule } from "expo";
import { Platform } from "react-native";
import { currentText } from "@/shared/lib/text";

interface CutoutOverlayNativeModule {
  syncCutoutOverlay(): void;
  setCutoutOverlayForeground(active: boolean): void;
  setCutoutOverlayStrings(values: string): void;
  setCutoutOverlayEnabled(enabled: boolean): void;
  cutoutOverlayEnabled(): boolean;
  canDrawCutoutOverlay(): boolean;
  openCutoutOverlaySettings(): void;
}

let loaded: CutoutOverlayNativeModule | null | undefined;
const listeners = new Set<() => void>();

function notify(): void {
  for (const listener of listeners) listener();
}

export function subscribeCutoutOverlay(listener: () => void): () => void {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

function overlayModule(): CutoutOverlayNativeModule | null {
  if (Platform.OS !== "android") return null;
  if (loaded !== undefined) return loaded;
  const native = requireOptionalNativeModule<CutoutOverlayNativeModule>("OpenBotLiveUpdates");
  loaded = native && typeof native.setCutoutOverlayEnabled === "function" ? native : null;
  return loaded;
}

function overlayStrings(): string {
  const { t } = currentText();
  return JSON.stringify({
    done: t("mobile.liveActivity.cutout.done"),
    doneDetail: t("mobile.liveActivity.cutout.doneDetail", { name: "__OPENBOT_NAME__" }).replace(
      "__OPENBOT_NAME__",
      "{name}",
    ),
    channel: t("mobile.settings.liveUpdates.overlayChannel"),
    hint: t("mobile.settings.liveUpdates.overlayHint"),
  });
}

export function cutoutOverlayAvailable(): boolean {
  return overlayModule() !== null;
}

export function cutoutOverlayEnabled(): boolean {
  try {
    return overlayModule()?.cutoutOverlayEnabled() ?? false;
  } catch {
    return false;
  }
}

export function canDrawCutoutOverlay(): boolean {
  try {
    return overlayModule()?.canDrawCutoutOverlay() ?? false;
  } catch {
    return false;
  }
}

export function cutoutOverlayActive(): boolean {
  return cutoutOverlayEnabled() && canDrawCutoutOverlay();
}

export function setCutoutOverlayEnabled(enabled: boolean): void {
  const native = overlayModule();
  if (!native) return;
  try {
    native.setCutoutOverlayStrings(overlayStrings());
    native.setCutoutOverlayEnabled(enabled);
  } catch {
  } finally {
    notify();
  }
}

export function syncCutoutOverlay(): void {
  const native = overlayModule();
  if (!native) return;
  try {
    native.setCutoutOverlayStrings(overlayStrings());
    native.syncCutoutOverlay();
  } catch {
  } finally {
    notify();
  }
}

export function setCutoutOverlayForeground(active: boolean): void {
  try {
    overlayModule()?.setCutoutOverlayForeground(active);
  } catch {}
}

export function openCutoutOverlaySettings(): void {
  try {
    overlayModule()?.openCutoutOverlaySettings();
  } catch {}
}
