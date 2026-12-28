import type { AvatarMood } from "@openbot/brand/bloub-avatar-motion";
import { StatusBar } from "expo-status-bar";
import { Typography } from "heroui-native";
import { useEffect, useMemo, useSyncExternalStore } from "react";
import { BackHandler, Pressable, StyleSheet, useWindowDimensions, View } from "react-native";
import Animated, {
  cancelAnimation,
  Easing,
  Extrapolation,
  interpolate,
  useAnimatedStyle,
  useSharedValue,
  withRepeat,
  withSpring,
  withTiming,
} from "react-native-reanimated";
import { useSafeAreaInsets } from "react-native-safe-area-context";
import { useCSSVariable } from "uniwind";
import { BloubAvatarPreview } from "@/features/agents/components/bloub-avatar";
import {
  cutoutOverlayActive,
  setCutoutOverlayForeground,
  subscribeCutoutOverlay,
  syncCutoutOverlay,
} from "@/features/live-activity/model/cutout-overlay";
import { type MobileAgent, useMobileWorkspaceSelector } from "@/features/workspace/context/mobile-workspace-context";
import { useLoopingMotion, useReducedMotion } from "@/shared/lib/motion";
import { type MobileText, useText } from "@/shared/lib/text";
import { useAppForeground } from "@/shared/lib/use-app-foreground";
import { Check, CircleAlert, CircleQuestionMark, LoaderCircle } from "@/shared/ui/icons";
import type { CutoutIslandActivity } from "../model/cutout-island-activity";
import { CUTOUT_ISLAND_AVATAR_SIZE, cutoutIslandGeometry } from "../model/cutout-island-geometry";
import type { CutoutIslandPhase, CutoutIslandState, CutoutIslandWaitReason } from "../model/cutout-island-state";
import { useCutoutIsland } from "./use-cutout-island";
import { useDisplayCutout } from "./use-display-cutout";

const ISLAND_INK = "#ffffff";
const ISLAND_MUTED = "rgba(255, 255, 255, 0.72)";
const ISLAND_BADGE_TEXT = {
  working: "#c3ccff",
  responding: "#c7dbff",
  waiting: "#ffc46b",
  done: "#6ee7a0",
} as const satisfies Record<CutoutIslandPhase, string>;
const ISLAND_BADGE_BACKGROUND = {
  working: "rgba(105, 96, 241, 0.32)",
  responding: "rgba(0, 124, 247, 0.28)",
  waiting: "rgba(255, 148, 18, 0.24)",
  done: "rgba(49, 207, 118, 0.22)",
} as const satisfies Record<CutoutIslandPhase, string>;
const EXPANDED_RADIUS = 32;
const EXPANDED_PADDING_X = 16;
const EXPANDED_PADDING_BOTTOM = 10;
const EXPANDED_AVATAR_SIZE = 36;
const SPRING = { damping: 26, stiffness: 320, mass: 0.9 } as const;

function avatarMoodFor(phase: CutoutIslandPhase): AvatarMood {
  if (phase === "working" || phase === "responding") return "working";
  if (phase === "waiting") return "waiting";
  return "responded";
}

function statusLabel(phase: CutoutIslandPhase, reason: CutoutIslandWaitReason | null, t: MobileText["t"]) {
  if (phase === "working") return t("mobile.liveActivity.badge.working");
  if (phase === "responding") return t("mobile.liveActivity.cutout.responding");
  if (phase === "done") return t("mobile.liveActivity.cutout.done");
  if (reason === "approval") return t("mobile.liveActivity.badge.approval");
  if (reason === "takeover") return t("mobile.liveActivity.badge.takeover");
  if (reason === "question") return t("mobile.liveActivity.badge.question");
  return t("mobile.liveActivity.cutout.waiting");
}

function detailLabel(state: CutoutIslandState, agentName: string, t: MobileText["t"]): string {
  if (state.phase === "done") return t("mobile.liveActivity.cutout.doneDetail", { name: agentName });
  if (state.detail) return state.detail;
  if (state.phase === "waiting") {
    if (state.reason === "approval") return t("mobile.liveActivity.cutout.approval", { name: agentName });
    if (state.reason === "takeover") return t("mobile.liveActivity.cutout.takeover", { name: agentName });
    return t("mobile.liveActivity.cutout.question", { name: agentName });
  }
  if (state.phase === "responding") {
    return t("mobile.liveActivity.cutout.respondingDetail", { name: agentName });
  }
  return t("mobile.liveActivity.cutout.workingDetail", { name: agentName });
}

export function CutoutIslandHost() {
  const foreground = useAppForeground();
  const overlayActive = useSyncExternalStore(subscribeCutoutOverlay, cutoutOverlayActive, () => false);
  useEffect(() => {
    setCutoutOverlayForeground(foreground);
    if (foreground) syncCutoutOverlay();
  }, [foreground]);
  const { island, toggle, activities } = useCutoutIsland();
  const agent = useMobileWorkspaceSelector((workspace) => {
    if (!island) return null;
    return (
      workspace.agents.find((candidate) => candidate.id === island.agentId && candidate.serverId === island.serverId) ??
      null
    );
  });
  if (overlayActive || !island || !agent) return null;
  return <CutoutIsland island={island} agent={agent} activities={activities} onToggle={toggle} />;
}

function CutoutIsland({
  island,
  agent,
  activities,
  onToggle,
}: {
  island: CutoutIslandState;
  agent: MobileAgent;
  activities: readonly CutoutIslandActivity<MobileAgent>[];
  onToggle: () => void;
}) {
  const { t } = useText();
  const { width, height } = useWindowDimensions();
  const insets = useSafeAreaInsets();
  const reduced = useReducedMotion();
  const cutout = useDisplayCutout(width, height, true);
  const geometry = useMemo(
    () =>
      cutoutIslandGeometry({
        windowWidth: width,
        windowHeight: height,
        topInset: insets.top,
        cutout,
      }),
    [width, height, insets.top, cutout],
  );
  const islandBackground = String(useCSSVariable("--openbot-bg-notch") ?? "#000000");
  const expanded = island.expanded;
  const open = useSharedValue(expanded ? 1 : 0);
  const status = statusLabel(island.phase, island.reason, t);
  const detail = detailLabel(island, agent.name, t);
  const badgeColor = ISLAND_BADGE_TEXT[island.phase];
  const badgeBackground = ISLAND_BADGE_BACKGROUND[island.phase];
  const statusDescription = t("mobile.liveActivity.cutout.status", {
    name: agent.name,
    status,
    detail,
  });
  const accessibilityHint = expanded
    ? t("mobile.liveActivity.cutout.collapseHint")
    : t("mobile.liveActivity.cutout.expandHint");
  const multiAgent = island.phase !== "done" && activities.length > 1;
  const overflowCount = Math.max(0, activities.length - 3);
  const multiRows = Math.min(activities.length, 3) + (overflowCount > 0 ? 1 : 0);
  const expandedHeight = multiAgent
    ? Math.max(
        geometry.expanded.height,
        geometry.expandedContentTop + multiRows * 20 + Math.max(0, multiRows - 1) * 4 + 12,
      )
    : geometry.expanded.height;

  useEffect(() => {
    const target = expanded ? 1 : 0;
    if (reduced) {
      cancelAnimation(open);
      open.set(target);
      return;
    }
    open.set(withSpring(target, SPRING));
  }, [expanded, reduced, open]);

  useEffect(() => {
    if (!expanded) return;
    const subscription = BackHandler.addEventListener("hardwareBackPress", () => {
      onToggle();
      return true;
    });
    return () => subscription.remove();
  }, [expanded, onToggle]);

  const boardStyle = useAnimatedStyle(() => {
    const progress = open.get();
    return {
      left: interpolate(progress, [0, 1], [geometry.compact.left, geometry.expanded.left], Extrapolation.CLAMP),
      top: interpolate(progress, [0, 1], [geometry.compact.top, geometry.expanded.top], Extrapolation.CLAMP),
      width: interpolate(progress, [0, 1], [geometry.compact.width, geometry.expanded.width], Extrapolation.CLAMP),
      height: interpolate(progress, [0, 1], [geometry.compact.height, expandedHeight], Extrapolation.CLAMP),
      borderRadius: interpolate(progress, [0, 1], [geometry.compact.height / 2, EXPANDED_RADIUS], Extrapolation.CLAMP),
    };
  });
  const compactLayerStyle = useAnimatedStyle(() => ({
    opacity: interpolate(open.get(), [0, 0.35], [1, 0], Extrapolation.CLAMP),
  }));
  const expandedLayerStyle = useAnimatedStyle(() => ({
    opacity: interpolate(open.get(), [0.45, 1], [0, 1], Extrapolation.CLAMP),
  }));
  const compactSlotTop = Math.round((geometry.compact.height - CUTOUT_ISLAND_AVATAR_SIZE) / 2);

  return (
    <View pointerEvents="box-none" style={[StyleSheet.absoluteFill, { direction: "ltr", elevation: 40, zIndex: 40 }]}>
      {expanded ? (
        <Pressable
          testID="cutout-island-backdrop"
          accessible={false}
          importantForAccessibility="no"
          onPress={onToggle}
          style={StyleSheet.absoluteFill}
        />
      ) : null}
      <Animated.View
        testID="cutout-island-board"
        pointerEvents="box-none"
        renderToHardwareTextureAndroid
        style={[
          styles.board,
          {
            backgroundColor: islandBackground,
            elevation: 16,
            shadowColor: "#000000",
            shadowOffset: { width: 0, height: 8 },
            shadowOpacity: 0.28,
            shadowRadius: 18,
          },
          boardStyle,
        ]}
      >
        <Animated.View
          pointerEvents="none"
          accessibilityElementsHidden
          importantForAccessibility="no-hide-descendants"
          style={[StyleSheet.absoluteFill, compactLayerStyle]}
        >
          <View style={[styles.compactSlot, { left: geometry.compactAvatarLeft, top: compactSlotTop }]}>
            <BloubAvatarPreview
              serverId={agent.serverId}
              seed={agent.avatarSeed}
              hue={agent.avatarHue}
              color={agent.avatarColor}
              avatarUrl={agent.avatarUrl}
              size={CUTOUT_ISLAND_AVATAR_SIZE}
              mood={avatarMoodFor(island.phase)}
              animateIdle={false}
            />
          </View>
          <View style={[styles.compactSlot, { left: geometry.compactGlyphLeft, top: compactSlotTop }]}>
            {multiAgent ? (
              <View style={[styles.countBadge, { backgroundColor: badgeBackground }]}>
                <Typography.Paragraph type="body-xs" style={[styles.countText, { color: badgeColor }]}>
                  {activities.length}
                </Typography.Paragraph>
              </View>
            ) : (
              <CompactGlyph phase={island.phase} reason={island.reason} color={badgeColor} />
            )}
          </View>
        </Animated.View>
        <Pressable
          testID="cutout-island-expanded"
          pointerEvents={expanded ? "auto" : "none"}
          accessible={expanded}
          accessibilityRole="button"
          accessibilityLabel={statusDescription}
          accessibilityHint={accessibilityHint}
          accessibilityState={{ expanded }}
          accessibilityViewIsModal={expanded}
          accessibilityElementsHidden={!expanded}
          importantForAccessibility={expanded ? "auto" : "no-hide-descendants"}
          onAccessibilityEscape={expanded ? onToggle : undefined}
          onPress={expanded ? onToggle : undefined}
          style={StyleSheet.absoluteFill}
        >
          <Animated.View
            pointerEvents="none"
            style={[
              multiAgent ? styles.multiList : styles.expandedContent,
              {
                top: geometry.expandedContentTop,
                left: EXPANDED_PADDING_X,
                right: EXPANDED_PADDING_X,
              },
              !multiAgent ? { bottom: EXPANDED_PADDING_BOTTOM } : null,
              expandedLayerStyle,
            ]}
          >
            {multiAgent ? (
              <>
                {activities.slice(0, 3).map((activity) => (
                  <View key={`${activity.agent.serverId}:${activity.agent.id}`} style={styles.agentRow}>
                    <BloubAvatarPreview
                      serverId={activity.agent.serverId}
                      seed={activity.agent.avatarSeed}
                      hue={activity.agent.avatarHue}
                      color={activity.agent.avatarColor}
                      avatarUrl={activity.agent.avatarUrl}
                      size={20}
                      mood={avatarMoodFor(activity.phase)}
                      animateIdle={false}
                    />
                    <Typography.Paragraph numberOfLines={1} type="body-sm" style={styles.rowName}>
                      {activity.agent.name}
                    </Typography.Paragraph>
                    <View style={[styles.badge, { backgroundColor: ISLAND_BADGE_BACKGROUND[activity.phase] }]}>
                      <Typography.Paragraph
                        numberOfLines={1}
                        type="body-xs"
                        style={[styles.badgeText, { color: ISLAND_BADGE_TEXT[activity.phase] }]}
                      >
                        {statusLabel(activity.phase, activity.reason, t)}
                      </Typography.Paragraph>
                    </View>
                    {activity.detail?.trim() ? (
                      <Typography.Paragraph numberOfLines={1} type="body-xs" style={styles.rowDetail}>
                        {activity.detail.trim()}
                      </Typography.Paragraph>
                    ) : null}
                  </View>
                ))}
                {overflowCount > 0 ? (
                  <Typography.Paragraph numberOfLines={1} type="body-xs" style={styles.moreAgents}>
                    {t("mobile.liveActivity.moreChats", { count: overflowCount })}
                  </Typography.Paragraph>
                ) : null}
              </>
            ) : (
              <>
                <BloubAvatarPreview
                  serverId={agent.serverId}
                  seed={agent.avatarSeed}
                  hue={agent.avatarHue}
                  color={agent.avatarColor}
                  avatarUrl={agent.avatarUrl}
                  size={EXPANDED_AVATAR_SIZE}
                  mood={avatarMoodFor(island.phase)}
                  animateIdle={false}
                />
                <View style={styles.expandedCopy}>
                  <View style={styles.titleRow}>
                    <Typography.Paragraph numberOfLines={1} type="body-sm" style={styles.name}>
                      {agent.name}
                    </Typography.Paragraph>
                    <View style={[styles.badge, { backgroundColor: badgeBackground }]}>
                      <Typography.Paragraph
                        numberOfLines={1}
                        type="body-xs"
                        style={[styles.badgeText, { color: badgeColor }]}
                      >
                        {status}
                      </Typography.Paragraph>
                    </View>
                  </View>
                  <Typography.Paragraph
                    numberOfLines={2}
                    type="body-xs"
                    accessibilityLiveRegion="polite"
                    style={styles.detail}
                  >
                    {detail}
                  </Typography.Paragraph>
                </View>
              </>
            )}
          </Animated.View>
        </Pressable>
      </Animated.View>
      {!expanded ? (
        <Pressable
          testID="cutout-island-hit"
          accessibilityRole="button"
          accessibilityLabel={statusDescription}
          accessibilityHint={accessibilityHint}
          accessibilityState={{ expanded }}
          onPress={onToggle}
          style={{
            position: "absolute",
            left: geometry.hit.left,
            top: geometry.hit.top,
            width: geometry.hit.width,
            height: geometry.hit.height,
            borderRadius: Math.min(geometry.hit.width, geometry.hit.height) / 2,
          }}
        />
      ) : null}
      {expanded ? <StatusBar style="light" animated /> : null}
    </View>
  );
}

function CompactGlyph({
  phase,
  reason,
  color,
}: {
  phase: CutoutIslandPhase;
  reason: CutoutIslandWaitReason | null;
  color: string;
}) {
  if (phase === "done") return <Check color={color} size={16} strokeWidth={2.2} />;
  if (phase === "waiting")
    return reason === "question" ? (
      <CircleQuestionMark color={color} size={17} />
    ) : (
      <CircleAlert color={color} size={17} />
    );
  return <BusyGlyph color={color} />;
}

function BusyGlyph({ color }: { color: string }) {
  const loops = useLoopingMotion();
  const turn = useSharedValue(0);
  useEffect(() => {
    if (!loops) {
      cancelAnimation(turn);
      turn.set(0);
      return;
    }
    turn.set(withRepeat(withTiming(1, { duration: 1_100, easing: Easing.linear }), -1, false));
    return () => cancelAnimation(turn);
  }, [loops, turn]);
  const style = useAnimatedStyle(() => ({ transform: [{ rotate: `${turn.get() * 360}deg` }] }));
  return (
    <Animated.View style={style}>
      <LoaderCircle color={color} size={17} strokeWidth={2} />
    </Animated.View>
  );
}

const styles = StyleSheet.create({
  board: {
    borderCurve: "continuous",
    overflow: "hidden",
    position: "absolute",
  },
  compactSlot: {
    alignItems: "center",
    height: CUTOUT_ISLAND_AVATAR_SIZE,
    justifyContent: "center",
    position: "absolute",
    width: CUTOUT_ISLAND_AVATAR_SIZE,
  },
  expandedContent: {
    alignItems: "center",
    flexDirection: "row",
    gap: 12,
    position: "absolute",
  },
  multiList: {
    gap: 4,
    position: "absolute",
  },
  agentRow: {
    alignItems: "center",
    flexDirection: "row",
    gap: 6,
    height: 20,
  },
  rowName: {
    color: ISLAND_INK,
    flexShrink: 0,
    fontWeight: "600",
    maxWidth: 96,
  },
  rowDetail: {
    color: ISLAND_MUTED,
    flex: 1,
    minWidth: 0,
  },
  moreAgents: {
    color: ISLAND_MUTED,
    marginLeft: 26,
  },
  countBadge: {
    alignItems: "center",
    borderRadius: 999,
    height: 22,
    justifyContent: "center",
    width: 22,
  },
  countText: {
    fontSize: 11,
    fontWeight: "700",
    lineHeight: 14,
  },
  expandedCopy: {
    flex: 1,
    gap: 2,
    minWidth: 0,
  },
  titleRow: {
    alignItems: "center",
    flexDirection: "row",
    gap: 8,
  },
  name: {
    color: ISLAND_INK,
    flexShrink: 1,
    fontWeight: "600",
  },
  badge: {
    borderRadius: 999,
    flexShrink: 0,
    paddingHorizontal: 7,
    paddingVertical: 2,
  },
  badgeText: {
    fontSize: 11,
    fontWeight: "600",
    lineHeight: 14,
  },
  detail: {
    color: ISLAND_MUTED,
  },
});
