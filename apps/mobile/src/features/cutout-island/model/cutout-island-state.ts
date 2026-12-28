export type CutoutIslandActivePhase = "working" | "responding" | "waiting";
export type CutoutIslandPhase = CutoutIslandActivePhase | "done";
export type CutoutIslandWaitReason = "question" | "approval" | "takeover";

export const CUTOUT_ISLAND_EVENT_HOLD_MS = 2_400;
export const CUTOUT_ISLAND_WAIT_HOLD_MS = 4_500;
export const CUTOUT_ISLAND_DONE_COLLAPSE_MS = 2_800;
export const CUTOUT_ISLAND_DONE_HIDE_MS = 5_600;

export interface CutoutIslandSnapshot {
  agentId: string;
  serverId: string;
  turnId: string | null;
  phase: CutoutIslandActivePhase;
  detail: string | null;
  reason: CutoutIslandWaitReason | null;
}

export interface CutoutIslandState {
  agentId: string;
  serverId: string;
  turnId: string | null;
  phase: CutoutIslandPhase;
  detail: string | null;
  reason: CutoutIslandWaitReason | null;
  expanded: boolean;
  pinned: "expanded" | "collapsed" | null;
  autoCollapseAt: number | null;
  hideAt: number | null;
}

export type CutoutIslandAction =
  | { type: "activity"; snapshot: CutoutIslandSnapshot | null; now: number }
  | { type: "toggle"; now: number }
  | { type: "tick"; now: number }
  | { type: "reset" };

function sameAgent(state: CutoutIslandState, snapshot: CutoutIslandSnapshot): boolean {
  return state.agentId === snapshot.agentId && state.serverId === snapshot.serverId;
}

function sameActiveState(state: CutoutIslandState, snapshot: CutoutIslandSnapshot, turnId: string | null): boolean {
  return (
    state.turnId === turnId &&
    state.phase === snapshot.phase &&
    state.detail === snapshot.detail &&
    state.reason === snapshot.reason
  );
}

function freshActiveState(snapshot: CutoutIslandSnapshot, now: number): CutoutIslandState {
  const waiting = snapshot.phase === "waiting";
  return {
    agentId: snapshot.agentId,
    serverId: snapshot.serverId,
    turnId: snapshot.turnId,
    phase: snapshot.phase,
    detail: snapshot.detail,
    reason: snapshot.reason,
    expanded: waiting,
    pinned: null,
    autoCollapseAt: waiting ? now + CUTOUT_ISLAND_WAIT_HOLD_MS : null,
    hideAt: null,
  };
}

function autoExpand(state: CutoutIslandState, now: number, holdMs: number): CutoutIslandState {
  return {
    ...state,
    expanded: true,
    pinned: null,
    autoCollapseAt: now + holdMs,
    hideAt: null,
  };
}

function doneState(state: CutoutIslandState, now: number): CutoutIslandState {
  return {
    ...state,
    phase: "done",
    detail: null,
    reason: null,
    expanded: true,
    pinned: null,
    autoCollapseAt: now + CUTOUT_ISLAND_DONE_COLLAPSE_MS,
    hideAt: now + CUTOUT_ISLAND_DONE_HIDE_MS,
  };
}

function continueActiveState(state: CutoutIslandState, snapshot: CutoutIslandSnapshot, now: number): CutoutIslandState {
  const turnId = snapshot.turnId ?? state.turnId;
  if (sameActiveState(state, snapshot, turnId)) return state;

  const turnChanged = snapshot.turnId !== null && state.turnId !== snapshot.turnId;
  const phaseChanged = state.phase !== snapshot.phase;
  const detailChanged = state.detail !== snapshot.detail;
  const reasonChanged = state.reason !== snapshot.reason;
  const waitingChanged =
    snapshot.phase === "waiting" && (phaseChanged || turnChanged || detailChanged || reasonChanged);
  const anchored = state.pinned === "expanded" ? "expanded" : turnChanged ? null : state.pinned;
  const next: CutoutIslandState = {
    ...state,
    turnId,
    phase: snapshot.phase,
    detail: snapshot.detail,
    reason: snapshot.reason,
    pinned: anchored,
  };

  if (waitingChanged) {
    if (anchored === "expanded") {
      next.expanded = true;
      next.autoCollapseAt = null;
    } else if (anchored === "collapsed") {
      next.expanded = false;
      next.autoCollapseAt = null;
    } else {
      return autoExpand(next, now, CUTOUT_ISLAND_WAIT_HOLD_MS);
    }
    return next;
  }

  if (state.phase === "waiting" && snapshot.phase !== "waiting" && !turnChanged) {
    if (state.expanded && anchored === null) {
      next.expanded = false;
      next.autoCollapseAt = null;
    }
    return next;
  }

  const meaningfulEvent = turnChanged || phaseChanged || detailChanged || reasonChanged;
  if (meaningfulEvent && anchored !== "collapsed" && anchored !== "expanded") {
    return autoExpand(next, now, CUTOUT_ISLAND_EVENT_HOLD_MS);
  }
  return next;
}

export function reduceCutoutIsland(
  state: CutoutIslandState | null,
  action: CutoutIslandAction,
): CutoutIslandState | null {
  if (action.type === "reset") return null;

  if (action.type === "toggle") {
    if (!state) return state;
    if (state.phase === "done") return null;
    if (state.expanded) {
      return { ...state, expanded: false, pinned: "collapsed", autoCollapseAt: null };
    }
    return { ...state, expanded: true, pinned: "expanded", autoCollapseAt: null };
  }

  if (action.type === "tick") {
    if (!state) return state;
    if (state.hideAt !== null && action.now >= state.hideAt) return null;
    if (state.expanded && state.autoCollapseAt !== null && action.now >= state.autoCollapseAt) {
      return { ...state, expanded: false, autoCollapseAt: null };
    }
    return state;
  }

  const { snapshot, now } = action;
  if (!snapshot) {
    if (!state || state.phase === "done") return state;
    return doneState(state, now);
  }

  if (!state || !sameAgent(state, snapshot)) return freshActiveState(snapshot, now);
  if (state.phase === "done") {
    const next = freshActiveState(snapshot, now);
    return snapshot.phase === "waiting" ? next : autoExpand(next, now, CUTOUT_ISLAND_EVENT_HOLD_MS);
  }
  return continueActiveState(state, snapshot, now);
}

export function nextCutoutIslandTimer(state: CutoutIslandState | null): number | null {
  if (!state) return null;
  const times: number[] = [];
  if (state.expanded && state.autoCollapseAt !== null) times.push(state.autoCollapseAt);
  if (state.hideAt !== null) times.push(state.hideAt);
  return times.length > 0 ? Math.min(...times) : null;
}
