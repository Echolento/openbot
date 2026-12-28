import { requireOptionalNativeModule } from "expo";
import { PixelRatio, Platform } from "react-native";
import type { CutoutBounds } from "./cutout-island-geometry";

interface NativeCutoutBounds {
  x: number;
  y: number;
  width: number;
  height: number;
}

interface DisplayCutoutModule {
  getCutoutBounds(): Promise<NativeCutoutBounds | null>;
}

const nativeModule: DisplayCutoutModule | null =
  Platform.OS === "android" ? requireOptionalNativeModule<DisplayCutoutModule>("OpenBotDisplayCutout") : null;

export async function readDisplayCutoutBounds(): Promise<CutoutBounds | null> {
  if (!nativeModule) return null;
  try {
    const bounds = await nativeModule.getCutoutBounds();
    if (!bounds) return null;
    const density = PixelRatio.get();
    if (!(density > 0)) return null;
    return {
      x: bounds.x / density,
      y: bounds.y / density,
      width: bounds.width / density,
      height: bounds.height / density,
    };
  } catch {
    return null;
  }
}
