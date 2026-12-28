export interface CutoutBounds {
  x: number;
  y: number;
  width: number;
  height: number;
}

export interface CutoutIslandBox {
  left: number;
  top: number;
  width: number;
  height: number;
}

export const CUTOUT_ISLAND_MIN_COMPACT_WIDTH = 108;
export const CUTOUT_ISLAND_MIN_COMPACT_HEIGHT = 36;
export const CUTOUT_ISLAND_EXPANDED_WIDTH = 372;
export const CUTOUT_ISLAND_EXPANDED_HEIGHT = 104;
export const CUTOUT_ISLAND_AVATAR_SIZE = 24;
export const CUTOUT_ISLAND_SLOT_SIZE = 24;
export const CUTOUT_ISLAND_SLOT_GAP = 6;
export const CUTOUT_ISLAND_SIDE_ROOM = 84;
export const CUTOUT_ISLAND_VERTICAL_PADDING = 8;
export const CUTOUT_ISLAND_HIT_PADDING_X = 12;
export const CUTOUT_ISLAND_HIT_PADDING_Y = 10;
export const CUTOUT_ISLAND_MIN_HIT_WIDTH = 48;
export const CUTOUT_ISLAND_MIN_HIT_HEIGHT = 52;
export const CUTOUT_ISLAND_COMPACT_EDGE = 4;
export const CUTOUT_ISLAND_EXPANDED_EDGE = 12;
export const CUTOUT_ISLAND_EXPANDED_CONTENT_TOP = 44;
export const CUTOUT_ISLAND_EXPANDED_BOTTOM_ROOM = 60;

const FALLBACK_CUTOUT_SIZE = 24;
const FALLBACK_CENTER_Y = 18;
const SLOT_INSET = 8;

export interface CutoutIslandGeometry {
  cutout: CutoutBounds;
  cutoutCenterX: number;
  cutoutCenterY: number;
  compact: CutoutIslandBox;
  expanded: CutoutIslandBox;
  hit: CutoutIslandBox;
  compactAvatarLeft: number;
  compactGlyphLeft: number;
  expandedContentTop: number;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null;
}

function clamp(value: number, minimum: number, maximum: number): number {
  if (maximum < minimum) return minimum;
  return Math.min(maximum, Math.max(minimum, value));
}

export function validCutoutBounds(value: unknown, windowWidth: number, windowHeight: number): CutoutBounds | null {
  if (!isRecord(value)) return null;
  const { x, y, height, width } = value;
  if (
    typeof x !== "number" ||
    typeof y !== "number" ||
    typeof width !== "number" ||
    typeof height !== "number" ||
    !Number.isFinite(x) ||
    !Number.isFinite(y) ||
    !Number.isFinite(width) ||
    !Number.isFinite(height)
  )
    return null;
  if (width < 8 || height < 8 || x < 0 || y < 0) return null;
  if (x + width > windowWidth + 1 || y + height > windowHeight + 1) return null;
  return { x, y, width, height };
}

export function cutoutIslandGeometry(input: {
  windowWidth: number;
  windowHeight: number;
  topInset: number;
  cutout: CutoutBounds | null;
}): CutoutIslandGeometry {
  const { windowWidth, windowHeight, topInset, cutout: measured } = input;
  const cutout = validCutoutBounds(measured, windowWidth, windowHeight) ?? fallbackCutout(windowWidth, topInset);
  const cutoutCenterX = cutout.x + cutout.width / 2;
  const cutoutCenterY = cutout.y + cutout.height / 2;

  const compactWidth = Math.max(CUTOUT_ISLAND_MIN_COMPACT_WIDTH, Math.ceil(cutout.width + CUTOUT_ISLAND_SIDE_ROOM));
  const compactHeight = Math.max(
    CUTOUT_ISLAND_MIN_COMPACT_HEIGHT,
    Math.ceil(cutout.height + CUTOUT_ISLAND_VERTICAL_PADDING * 2),
  );
  const pillTop = Math.max(0, Math.round(cutoutCenterY - compactHeight / 2));
  const compactLeft = Math.round(
    clamp(
      cutoutCenterX - compactWidth / 2,
      CUTOUT_ISLAND_COMPACT_EDGE,
      Math.max(CUTOUT_ISLAND_COMPACT_EDGE, windowWidth - compactWidth - CUTOUT_ISLAND_COMPACT_EDGE),
    ),
  );
  const cutoutCenterInCompact = cutoutCenterX - compactLeft;
  const slotMaximum = compactWidth - SLOT_INSET - CUTOUT_ISLAND_SLOT_SIZE;
  const compactAvatarLeft = Math.round(
    clamp(
      cutoutCenterInCompact - cutout.width / 2 - CUTOUT_ISLAND_SLOT_GAP - CUTOUT_ISLAND_SLOT_SIZE,
      SLOT_INSET,
      slotMaximum,
    ),
  );
  const compactGlyphLeft = Math.round(
    clamp(cutoutCenterInCompact + cutout.width / 2 + CUTOUT_ISLAND_SLOT_GAP, SLOT_INSET, slotMaximum),
  );

  const expandedWidth = Math.max(
    compactWidth,
    Math.min(CUTOUT_ISLAND_EXPANDED_WIDTH, Math.max(0, Math.floor(windowWidth - CUTOUT_ISLAND_EXPANDED_EDGE * 2))),
  );
  const expandedEdge = Math.max(
    0,
    Math.min(CUTOUT_ISLAND_EXPANDED_EDGE, Math.floor((windowWidth - expandedWidth) / 2)),
  );
  const expandedLeft = Math.round(
    clamp(cutoutCenterX - expandedWidth / 2, expandedEdge, windowWidth - expandedWidth - expandedEdge),
  );
  const expandedContentTop = Math.max(
    CUTOUT_ISLAND_EXPANDED_CONTENT_TOP,
    Math.ceil(cutout.y + cutout.height - pillTop + CUTOUT_ISLAND_VERTICAL_PADDING),
  );
  const expandedHeight = Math.max(
    CUTOUT_ISLAND_EXPANDED_HEIGHT,
    expandedContentTop + CUTOUT_ISLAND_EXPANDED_BOTTOM_ROOM,
  );

  const hitWidth = Math.max(CUTOUT_ISLAND_MIN_HIT_WIDTH, Math.ceil(cutout.width + CUTOUT_ISLAND_HIT_PADDING_X * 2));
  const hitHeight = Math.max(CUTOUT_ISLAND_MIN_HIT_HEIGHT, Math.ceil(cutout.height + CUTOUT_ISLAND_HIT_PADDING_Y * 2));
  const hitLeft = Math.round(clamp(cutoutCenterX - hitWidth / 2, 0, Math.max(0, windowWidth - hitWidth)));
  const hitTop = Math.round(clamp(cutoutCenterY - hitHeight / 2, 0, Math.max(0, windowHeight - hitHeight)));

  return {
    cutout,
    cutoutCenterX,
    cutoutCenterY,
    compact: { left: compactLeft, top: pillTop, width: compactWidth, height: compactHeight },
    expanded: { left: expandedLeft, top: pillTop, width: expandedWidth, height: expandedHeight },
    hit: { left: hitLeft, top: hitTop, width: hitWidth, height: hitHeight },
    compactAvatarLeft,
    compactGlyphLeft,
    expandedContentTop,
  };
}

function fallbackCutout(windowWidth: number, topInset: number): CutoutBounds {
  const centerY = Math.max(FALLBACK_CENTER_Y, topInset / 2);
  return {
    x: (windowWidth - FALLBACK_CUTOUT_SIZE) / 2,
    y: centerY - FALLBACK_CUTOUT_SIZE / 2,
    width: FALLBACK_CUTOUT_SIZE,
    height: FALLBACK_CUTOUT_SIZE,
  };
}
