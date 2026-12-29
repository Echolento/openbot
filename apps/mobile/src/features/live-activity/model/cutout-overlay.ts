import { requireOptionalNativeModule } from "expo";
import { Platform } from "react-native";
import { z } from "zod";
import { currentText } from "@/shared/lib/text";

interface CutoutOverlayNativeModule {
  syncCutoutOverlay(): void;
  setCutoutOverlayForeground(active: boolean): void;
  setCutoutOverlayStrings(values: string): void;
  setCutoutOverlayEnabled(enabled: boolean): void;
  cutoutOverlayEnabled(): boolean;
  cutoutOverlayAppearance(): string;
  setCutoutOverlayAppearance(widthPercent: number, heightPercent: number): void;
  cutoutOverlayLockScreen(): string;
  setCutoutOverlayLockScreen(style: string): void;
  canDrawCutoutOverlay(): boolean;
  openCutoutOverlaySettings(): void;
}

export interface CutoutOverlayAppearance {
  widthPercent: number;
  heightPercent: number;
}

/** Same slider ranges as the laptop Dynamic Island settings. */
export const CUTOUT_OVERLAY_APPEARANCE_LIMITS = {
  widthPercent: { min: 20, max: 130, step: 5 },
  heightPercent: { min: 75, max: 125, step: 5 },
} as const;

export const CUTOUT_OVERLAY_APPEARANCE_DEFAULT: CutoutOverlayAppearance = {
  widthPercent: 100,
  heightPercent: 100,
};

/** Samsung Now Bar shows the promoted notification; the island card is OpenBot's own overlay. */
export type CutoutLockScreenStyle = "nowbar" | "island";

export const CUTOUT_LOCK_SCREEN_DEFAULT: CutoutLockScreenStyle = "nowbar";

const lockScreenSchema = z.enum(["nowbar", "island"]);

function clampPercent(value: unknown, limit: { min: number; max: number; step: number }, fallback: number): number {
  if (typeof value !== "number" || !Number.isFinite(value)) return fallback;
  const stepped = Math.round(value / limit.step) * limit.step;
  return Math.min(limit.max, Math.max(limit.min, stepped));
}

const appearanceSchema = z.object({
  widthPercent: z.number().optional(),
  heightPercent: z.number().optional(),
});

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

export function cutoutOverlayAppearance(): CutoutOverlayAppearance {
  try {
    const raw = overlayModule()?.cutoutOverlayAppearance();
    if (!raw) return CUTOUT_OVERLAY_APPEARANCE_DEFAULT;
    const parsed = appearanceSchema.safeParse(JSON.parse(raw));
    const values = parsed.success ? parsed.data : {};
    return {
      widthPercent: clampPercent(
        values.widthPercent,
        CUTOUT_OVERLAY_APPEARANCE_LIMITS.widthPercent,
        CUTOUT_OVERLAY_APPEARANCE_DEFAULT.widthPercent,
      ),
      heightPercent: clampPercent(
        values.heightPercent,
        CUTOUT_OVERLAY_APPEARANCE_LIMITS.heightPercent,
        CUTOUT_OVERLAY_APPEARANCE_DEFAULT.heightPercent,
      ),
    };
  } catch {
    return CUTOUT_OVERLAY_APPEARANCE_DEFAULT;
  }
}

export function setCutoutOverlayAppearance(appearance: CutoutOverlayAppearance): void {
  const next = {
    widthPercent: clampPercent(
      appearance.widthPercent,
      CUTOUT_OVERLAY_APPEARANCE_LIMITS.widthPercent,
      CUTOUT_OVERLAY_APPEARANCE_DEFAULT.widthPercent,
    ),
    heightPercent: clampPercent(
      appearance.heightPercent,
      CUTOUT_OVERLAY_APPEARANCE_LIMITS.heightPercent,
      CUTOUT_OVERLAY_APPEARANCE_DEFAULT.heightPercent,
    ),
  };
  try {
    overlayModule()?.setCutoutOverlayAppearance(next.widthPercent, next.heightPercent);
  } catch {
  } finally {
    notify();
  }
}

export function cutoutOverlayLockScreen(): CutoutLockScreenStyle {
  try {
    const parsed = lockScreenSchema.safeParse(overlayModule()?.cutoutOverlayLockScreen());
    return parsed.success ? parsed.data : CUTOUT_LOCK_SCREEN_DEFAULT;
  } catch {
    return CUTOUT_LOCK_SCREEN_DEFAULT;
  }
}

export function setCutoutOverlayLockScreen(style: CutoutLockScreenStyle): void {
  try {
    overlayModule()?.setCutoutOverlayLockScreen(style);
  } catch {
  } finally {
    notify();
  }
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
