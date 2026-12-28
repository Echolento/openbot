import { useEffect, useState } from "react";
import { useAppForeground } from "@/shared/lib/use-app-foreground";
import type { CutoutBounds } from "../model/cutout-island-geometry";
import { readDisplayCutoutBounds } from "../model/cutout-native";

export function useDisplayCutout(windowWidth: number, windowHeight: number, enabled: boolean): CutoutBounds | null {
  const foreground = useAppForeground();
  const [cutout, setCutout] = useState<CutoutBounds | null>(null);

  useEffect(() => {
    if (!enabled || !foreground) return;
    let active = true;
    void readDisplayCutoutBounds().then((next) => {
      if (active) setCutout(next);
    });
    return () => {
      active = false;
    };
  }, [enabled, foreground, windowWidth, windowHeight]);

  return cutout;
}
