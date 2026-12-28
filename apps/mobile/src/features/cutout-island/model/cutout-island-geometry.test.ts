import { describe, expect, it } from "vitest";
import {
  CUTOUT_ISLAND_EXPANDED_BOTTOM_ROOM,
  CUTOUT_ISLAND_EXPANDED_CONTENT_TOP,
  CUTOUT_ISLAND_EXPANDED_HEIGHT,
  CUTOUT_ISLAND_MIN_COMPACT_HEIGHT,
  CUTOUT_ISLAND_MIN_COMPACT_WIDTH,
  CUTOUT_ISLAND_MIN_HIT_HEIGHT,
  CUTOUT_ISLAND_MIN_HIT_WIDTH,
  cutoutIslandGeometry,
  validCutoutBounds,
} from "./cutout-island-geometry";

const PHONE = { windowWidth: 384, windowHeight: 854, topInset: 32 };

describe("validCutoutBounds", () => {
  it("accepts a finite cutout inside the window", () => {
    expect(validCutoutBounds({ x: 168, y: 12, width: 48, height: 16 }, 384, 854)).toEqual({
      x: 168,
      y: 12,
      width: 48,
      height: 16,
    });
  });

  it("rejects missing, malformed, negative, tiny or off-window cutouts", () => {
    expect(validCutoutBounds(null, 384, 854)).toBeNull();
    expect(validCutoutBounds("cutout", 384, 854)).toBeNull();
    expect(validCutoutBounds({ x: Number.NaN, y: 12, width: 48, height: 16 }, 384, 854)).toBeNull();
    expect(validCutoutBounds({ x: -1, y: 12, width: 48, height: 16 }, 384, 854)).toBeNull();
    expect(validCutoutBounds({ x: 168, y: 0, width: 4, height: 16 }, 384, 854)).toBeNull();
    expect(validCutoutBounds({ x: 360, y: 12, width: 48, height: 16 }, 384, 854)).toBeNull();
    expect(validCutoutBounds({ x: 168, y: 850, width: 48, height: 16 }, 384, 854)).toBeNull();
    expect(validCutoutBounds({ x: 168, y: 12, width: 48, height: Number.POSITIVE_INFINITY }, 384, 854)).toBeNull();
  });
});

describe("cutoutIslandGeometry", () => {
  it("falls back to a centered cutout when the phone reports none", () => {
    const geometry = cutoutIslandGeometry({ ...PHONE, cutout: null });
    expect(geometry.cutout).toEqual({ x: 180, y: 6, width: 24, height: 24 });
    expect(geometry.compact).toEqual({ left: 138, top: 0, width: 108, height: 40 });
    expect(geometry.hit).toEqual({ left: 168, top: 0, width: 48, height: 52 });
    expect(geometry.expanded).toEqual({ left: 12, top: 0, width: 360, height: 104 });
  });

  it("still uses the centered fallback when native bounds are invalid", () => {
    const fallback = cutoutIslandGeometry({ ...PHONE, cutout: null });
    expect(cutoutIslandGeometry({ ...PHONE, cutout: { x: -40, y: 0, width: 20, height: 20 } })).toEqual(fallback);
    expect(cutoutIslandGeometry({ ...PHONE, cutout: { x: 0, y: 0, width: 900, height: 20 } })).toEqual(fallback);
  });

  it("wraps a measured camera cutout and keeps avatar and glyph on either side", () => {
    const cutout = { x: 168, y: 12, width: 48, height: 16 };
    const geometry = cutoutIslandGeometry({ ...PHONE, cutout });
    expect(geometry.cutout).toEqual(cutout);
    expect(geometry.cutoutCenterX).toBe(192);
    expect(geometry.cutoutCenterY).toBe(20);
    expect(geometry.compact).toEqual({ left: 126, top: 2, width: 132, height: 36 });
    expect(geometry.compactAvatarLeft).toBe(12);
    expect(geometry.compactGlyphLeft).toBe(96);
    expect(geometry.hit).toEqual({ left: 156, top: 0, width: 72, height: 52 });
    expect(geometry.expanded).toEqual({ left: 12, top: 2, width: 360, height: 104 });
    expect(geometry.expandedContentTop).toBe(CUTOUT_ISLAND_EXPANDED_CONTENT_TOP);
  });

  it("never lets the invisible hit ring be smaller than the minimum tap target", () => {
    const cutout = { x: 188, y: 18, width: 8, height: 8 };
    const geometry = cutoutIslandGeometry({ ...PHONE, cutout });
    expect(geometry.compact.width).toBe(CUTOUT_ISLAND_MIN_COMPACT_WIDTH);
    expect(geometry.compact.height).toBe(CUTOUT_ISLAND_MIN_COMPACT_HEIGHT);
    expect(geometry.hit.width).toBe(CUTOUT_ISLAND_MIN_HIT_WIDTH);
    expect(geometry.hit.height).toBe(CUTOUT_ISLAND_MIN_HIT_HEIGHT);
  });

  it("keeps the compact pill and hidden slots inside the window near an edge", () => {
    const geometry = cutoutIslandGeometry({
      ...PHONE,
      cutout: { x: 0, y: 10, width: 30, height: 30 },
    });
    expect(geometry.compact.left).toBeGreaterThanOrEqual(4);
    expect(geometry.compact.left + geometry.compact.width).toBeLessThanOrEqual(PHONE.windowWidth - 4);
    expect(geometry.compactAvatarLeft).toBeGreaterThanOrEqual(8);
    expect(geometry.compactGlyphLeft + 24).toBeLessThanOrEqual(geometry.compact.width - 8);
    expect(geometry.hit.left).toBeGreaterThanOrEqual(0);
    expect(geometry.hit.left + geometry.hit.width).toBeLessThanOrEqual(PHONE.windowWidth);
  });

  it("grows the expanded panel below a tall cutout instead of covering the camera hole", () => {
    const cutout = { x: 170, y: 12, width: 44, height: 42 };
    const geometry = cutoutIslandGeometry({ ...PHONE, cutout });
    const cutoutBottomInPill = cutout.y + cutout.height - geometry.compact.top;
    expect(geometry.expandedContentTop).toBeGreaterThan(cutoutBottomInPill);
    expect(geometry.expanded.height).toBeGreaterThanOrEqual(
      geometry.expandedContentTop + CUTOUT_ISLAND_EXPANDED_BOTTOM_ROOM,
    );
    expect(geometry.expanded.height).toBeGreaterThanOrEqual(CUTOUT_ISLAND_EXPANDED_HEIGHT);
  });

  it("recomputes cleanly for a narrow window", () => {
    const geometry = cutoutIslandGeometry({
      windowWidth: 100,
      windowHeight: 300,
      topInset: 0,
      cutout: null,
    });
    expect(geometry.compact.left).toBe(4);
    expect(geometry.compact.width).toBe(CUTOUT_ISLAND_MIN_COMPACT_WIDTH);
    expect(geometry.compactAvatarLeft).toBeGreaterThanOrEqual(8);
    expect(geometry.compactGlyphLeft + 24).toBeLessThanOrEqual(geometry.compact.width - 8);
    expect(geometry.expanded.width).toBe(CUTOUT_ISLAND_MIN_COMPACT_WIDTH);
    expect(geometry.expanded.top).toBe(geometry.compact.top);
    expect(geometry.hit.left).toBeGreaterThanOrEqual(0);
  });
});
