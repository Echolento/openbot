import type { MobileAgentActivity } from "../../workspace/model/agent-activity";
import type { LiveWorkspaceState } from "../../workspace/model/live-workspace-store";
import { showsOnline } from "../../workspace/model/server-status";
import type { MobileThreadWait } from "../../workspace/model/thread-waits";
import type { MobileServer } from "../../workspace/model/workspace-types";
import type { CutoutIslandActivePhase, CutoutIslandWaitReason } from "./cutout-island-state";

export interface CutoutIslandAgent {
  id: string;
  serverId: string;
  name: string;
}

export type CutoutIslandServer = Pick<MobileServer, "id" | "state" | "resuming">;

export interface CutoutIslandActivity<Agent extends CutoutIslandAgent = CutoutIslandAgent> {
  agent: Agent;
  phase: CutoutIslandActivePhase;
  turnId: string | null;
  detail: string | null;
  reason: CutoutIslandWaitReason | null;
}

export interface CutoutIslandShownAgent {
  agentId: string | undefined;
  serverId?: string | null | undefined;
}

type IslandLiveState = Pick<LiveWorkspaceState, "activityByServer" | "threadWaitsByServer" | "workingAgentIdsByServer">;

const WAIT_PRIORITY: Record<CutoutIslandWaitReason, number> = {
  approval: 0,
  takeover: 1,
  question: 2,
};

function agentKey(serverId: string, agentId: string): string {
  return `${serverId}\u0000${agentId}`;
}

function firstQuestion(questions: MobileThreadWait["questions"]): string | null {
  const text = questions?.[0]?.question.trim();
  return text ? text : null;
}

function activityCandidate<Agent extends CutoutIslandAgent>(
  activity: MobileAgentActivity,
  agent: Agent,
): CutoutIslandActivity<Agent> {
  return {
    agent,
    phase: activity.phase,
    turnId: activity.turnId,
    detail: activity.detail?.trim() || null,
    reason: activity.phase === "waiting" ? (activity.reason ?? null) : null,
  };
}

function shownMatches(agent: CutoutIslandAgent, shown: CutoutIslandShownAgent | undefined): boolean {
  if (!shown?.agentId || agent.id !== shown.agentId) return false;
  return !shown.serverId || agent.serverId === shown.serverId;
}

export function selectCutoutIslandActivities<Agent extends CutoutIslandAgent>(
  agents: readonly Agent[],
  servers: readonly CutoutIslandServer[],
  live: IslandLiveState,
  shown?: CutoutIslandShownAgent,
): CutoutIslandActivity<Agent>[] {
  const agentsByKey = new Map<string, Agent>();
  for (const agent of agents) agentsByKey.set(agentKey(agent.serverId, agent.id), agent);

  const candidates = new Map<string, CutoutIslandActivity<Agent>>();

  for (const server of servers) {
    if (!showsOnline(server)) continue;
    const serverId = server.id;

    for (const [agentId, activity] of Object.entries(live.activityByServer[serverId] ?? {})) {
      const agent = agentsByKey.get(agentKey(serverId, agentId));
      if (!agent) continue;
      candidates.set(agentKey(serverId, agentId), activityCandidate(activity, agent));
    }

    for (const wait of live.threadWaitsByServer[serverId] ?? []) {
      const agent = agentsByKey.get(agentKey(serverId, wait.agentId));
      if (!agent) continue;
      const key = agentKey(serverId, wait.agentId);
      const existing = candidates.get(key);
      if (
        existing?.phase === "waiting" &&
        existing.reason &&
        WAIT_PRIORITY[existing.reason] <= WAIT_PRIORITY[wait.reason]
      )
        continue;
      candidates.set(key, {
        agent,
        phase: "waiting",
        turnId: wait.turnId,
        detail: firstQuestion(wait.questions) ?? existing?.detail ?? null,
        reason: wait.reason,
      });
    }

    for (const agentId of live.workingAgentIdsByServer[serverId] ?? []) {
      const key = agentKey(serverId, agentId);
      if (candidates.has(key)) continue;
      const agent = agentsByKey.get(key);
      if (!agent) continue;
      candidates.set(key, {
        agent,
        phase: "working",
        turnId: null,
        detail: null,
        reason: null,
      });
    }
  }

  const active = [...candidates.values()];
  if (active.length === 0) return [];

  const shownCandidate = active.find((candidate) => shownMatches(candidate.agent, shown));
  const ordered: CutoutIslandActivity<Agent>[] = [];
  const add = (candidate: CutoutIslandActivity<Agent> | undefined) => {
    if (candidate && !ordered.includes(candidate)) ordered.push(candidate);
  };
  const waiting = active
    .filter((candidate) => candidate.phase === "waiting")
    .sort((left, right) => WAIT_PRIORITY[left.reason ?? "question"] - WAIT_PRIORITY[right.reason ?? "question"]);
  if (waiting.length > 0) {
    if (shownCandidate?.phase === "waiting") add(shownCandidate);
    for (const candidate of waiting) add(candidate);
  }
  add(shownCandidate);
  for (const candidate of active) {
    if (candidate.phase === "responding") add(candidate);
  }
  for (const candidate of active) add(candidate);
  return ordered;
}

export function selectCutoutIslandActivity<Agent extends CutoutIslandAgent>(
  agents: readonly Agent[],
  servers: readonly CutoutIslandServer[],
  live: IslandLiveState,
  shown?: CutoutIslandShownAgent,
): CutoutIslandActivity<Agent> | null {
  return selectCutoutIslandActivities(agents, servers, live, shown)[0] ?? null;
}
