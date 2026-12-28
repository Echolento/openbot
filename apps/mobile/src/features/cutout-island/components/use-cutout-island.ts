import { useGlobalSearchParams, useSegments } from "expo-router";
import { useCallback, useEffect, useMemo, useRef, useState, useSyncExternalStore } from "react";
import { type MobileAgent, useMobileWorkspaceSelector } from "@/features/workspace/context/mobile-workspace-context";
import type { LiveWorkspaceState } from "@/features/workspace/model/live-workspace-store";
import type { MobileServer } from "@/features/workspace/model/workspace-types";
import { haptics } from "@/shared/lib/haptics";
import { useAppForeground } from "@/shared/lib/use-app-foreground";
import {
  type CutoutIslandActivity,
  type CutoutIslandShownAgent,
  selectCutoutIslandActivities,
} from "../model/cutout-island-activity";
import {
  type CutoutIslandSnapshot,
  type CutoutIslandState,
  nextCutoutIslandTimer,
  reduceCutoutIsland,
} from "../model/cutout-island-state";

const LIVE_KEYS = ["activityByServer", "threadWaitsByServer", "workingAgentIdsByServer"] as const;
const SHOWN_AGENT_SCREENS = new Set(["chat", "side-question", "task"]);

function firstParam(value: string | string[] | undefined): string | undefined {
  return Array.isArray(value) ? value[0] : value;
}

function useShownAgent(): CutoutIslandShownAgent | undefined {
  const screen = useSegments().at(-2);
  const params = useGlobalSearchParams<{
    agentId?: string | string[];
    serverId?: string | string[];
  }>();
  if (!screen || !SHOWN_AGENT_SCREENS.has(screen)) return undefined;
  const agentId = firstParam(params.agentId);
  if (!agentId) return undefined;
  return { agentId, serverId: firstParam(params.serverId) ?? null };
}

function useIslandActivities(shown: CutoutIslandShownAgent | undefined) {
  const agents = useMobileWorkspaceSelector((state) => state.agents);
  const servers = useMobileWorkspaceSelector((state) => state.servers);
  const liveState = useMobileWorkspaceSelector((state) => state.liveState);
  const subscribe = useCallback((listener: () => void) => liveState.subscribeKeys(LIVE_KEYS, listener), [liveState]);
  const shownAgentId = shown?.agentId;
  const shownServerId = shown?.serverId;
  const kept = useRef<{
    agents: readonly MobileAgent[];
    servers: readonly MobileServer[];
    live: LiveWorkspaceState;
    shownAgentId: string | undefined;
    shownServerId: string | null | undefined;
    value: readonly CutoutIslandActivity<MobileAgent>[];
  } | null>(null);
  const select = useCallback(() => {
    const live = liveState.get();
    const previous = kept.current;
    if (
      previous &&
      previous.agents === agents &&
      previous.servers === servers &&
      previous.live === live &&
      previous.shownAgentId === shownAgentId &&
      previous.shownServerId === shownServerId
    )
      return previous.value;
    const value = selectCutoutIslandActivities(
      agents,
      servers,
      live,
      shownAgentId ? { agentId: shownAgentId, serverId: shownServerId } : undefined,
    );
    kept.current = { agents, servers, live, shownAgentId, shownServerId, value };
    return value;
  }, [agents, servers, liveState, shownAgentId, shownServerId]);
  return useSyncExternalStore(subscribe, select);
}

function snapshotOf(activity: CutoutIslandActivity<MobileAgent> | null): CutoutIslandSnapshot | null {
  if (!activity) return null;
  return {
    agentId: activity.agent.id,
    serverId: activity.agent.serverId,
    turnId: activity.turnId,
    phase: activity.phase,
    detail: activity.detail,
    reason: activity.reason,
  };
}

export function useCutoutIsland() {
  const foreground = useAppForeground();
  const shown = useShownAgent();
  const activities = useIslandActivities(shown);
  const activity = activities[0] ?? null;
  const snapshot = useMemo(() => snapshotOf(activity), [activity]);
  const [island, setIsland] = useState<CutoutIslandState | null>(null);

  useEffect(() => {
    if (!foreground) {
      setIsland(null);
      return;
    }
    setIsland((current) => reduceCutoutIsland(current, { type: "activity", snapshot, now: Date.now() }));
  }, [foreground, snapshot]);

  const timerAt = nextCutoutIslandTimer(island);
  useEffect(() => {
    if (timerAt === null) return;
    const timer = setTimeout(
      () => {
        setIsland((current) => reduceCutoutIsland(current, { type: "tick", now: Math.max(Date.now(), timerAt) }));
      },
      Math.max(0, timerAt - Date.now()),
    );
    return () => clearTimeout(timer);
  }, [timerAt]);

  const toggle = useCallback(() => {
    void haptics.selection();
    setIsland((current) => reduceCutoutIsland(current, { type: "toggle", now: Date.now() }));
  }, []);

  return { island, toggle, activities };
}
