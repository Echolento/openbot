import { describe, expect, it } from "vitest";
import {
  CUTOUT_ISLAND_DONE_COLLAPSE_MS,
  CUTOUT_ISLAND_DONE_HIDE_MS,
  CUTOUT_ISLAND_EVENT_HOLD_MS,
  CUTOUT_ISLAND_WAIT_HOLD_MS,
  type CutoutIslandSnapshot,
  type CutoutIslandState,
  nextCutoutIslandTimer,
  reduceCutoutIsland,
} from "./cutout-island-state";

const T0 = 10_000;

function activity(
  state: CutoutIslandState | null,
  snapshot: CutoutIslandSnapshot | null,
  now: number,
): CutoutIslandState | null {
  return reduceCutoutIsland(state, { type: "activity", snapshot, now });
}

function working(overrides: Partial<CutoutIslandSnapshot> = {}): CutoutIslandSnapshot {
  return {
    agentId: "agent-1",
    serverId: "server-1",
    turnId: "turn-1",
    phase: "working",
    detail: null,
    reason: null,
    ...overrides,
  };
}

function waiting(overrides: Partial<CutoutIslandSnapshot> = {}): CutoutIslandSnapshot {
  return working({ phase: "waiting", reason: "question", detail: "Which file?", ...overrides });
}

function tick(state: CutoutIslandState | null, now: number): CutoutIslandState | null {
  return reduceCutoutIsland(state, { type: "tick", now });
}

function toggle(state: CutoutIslandState | null, now: number): CutoutIslandState | null {
  return reduceCutoutIsland(state, { type: "toggle", now });
}

describe("cutout island state", () => {
  it("stays hidden with no active agent and starts compact for a working agent", () => {
    expect(activity(null, null, T0)).toBeNull();
    const state = activity(null, working(), T0);
    expect(state).toMatchObject({
      agentId: "agent-1",
      phase: "working",
      expanded: false,
      pinned: null,
      autoCollapseAt: null,
      hideAt: null,
    });
    expect(nextCutoutIslandTimer(state)).toBeNull();
  });

  it("ignores repeated snapshots so live polling does not re-expand the island", () => {
    const state = activity(null, working(), T0);
    const expanded = toggle(state, T0 + 100);
    expect(activity(expanded, working(), T0 + 200)).toBe(expanded);
  });

  it("briefly expands on turn, phase and detail events, then collapses on its own", () => {
    const start = activity(null, working(), T0);
    for (const [index, event] of [
      working({ turnId: "turn-2" }),
      working({ turnId: "turn-2", phase: "responding" }),
      working({ turnId: "turn-2", phase: "responding", detail: "Writing the patch" }),
    ].entries()) {
      const now = T0 + 500 + index * 100;
      const next = activity(start, event, now);
      expect(next?.expanded).toBe(true);
      expect(next?.autoCollapseAt).toBe(now + CUTOUT_ISLAND_EVENT_HOLD_MS);
      expect(tick(next, now + CUTOUT_ISLAND_EVENT_HOLD_MS - 1)?.expanded).toBe(true);
      const collapsed = tick(next, now + CUTOUT_ISLAND_EVENT_HOLD_MS);
      expect(collapsed?.expanded).toBe(false);
      expect(collapsed?.autoCollapseAt).toBeNull();
      expect(collapsed?.phase).toBe(event.phase);
      expect(collapsed?.detail).toBe(event.detail);
    }
  });

  it("keeps an old event timer when another update arrives with no visible change", () => {
    const start = activity(null, working(), T0);
    const expanded = activity(start, working({ phase: "responding" }), T0 + 200);
    expect(expanded?.expanded).toBe(true);
    const unchanged = activity(expanded, working({ phase: "responding" }), T0 + 1_000);
    expect(unchanged).toBe(expanded);
    expect(nextCutoutIslandTimer(unchanged)).toBe(T0 + 200 + CUTOUT_ISLAND_EVENT_HOLD_MS);
  });

  it("opens a wait, holds it longer, then collapses to compact", () => {
    const state = activity(null, waiting(), T0);
    expect(state).toMatchObject({
      expanded: true,
      reason: "question",
      autoCollapseAt: T0 + CUTOUT_ISLAND_WAIT_HOLD_MS,
    });
    expect(nextCutoutIslandTimer(state)).toBe(T0 + CUTOUT_ISLAND_WAIT_HOLD_MS);
    expect(tick(state, T0 + CUTOUT_ISLAND_WAIT_HOLD_MS)?.expanded).toBe(false);
    expect(tick(state, T0 + CUTOUT_ISLAND_WAIT_HOLD_MS)?.phase).toBe("waiting");
  });

  it("extends the wait hold when a wait changes to a higher-priority reason", () => {
    const question = activity(null, waiting(), T0);
    const approval = activity(question, waiting({ reason: "approval", detail: "Run rm -rf build" }), T0 + 1_000);
    expect(approval?.expanded).toBe(true);
    expect(approval?.reason).toBe("approval");
    expect(approval?.autoCollapseAt).toBe(T0 + 1_000 + CUTOUT_ISLAND_WAIT_HOLD_MS);
  });

  it("collapses an auto-opened wait as soon as the agent goes back to work", () => {
    const state = activity(null, waiting(), T0);
    const resumed = activity(state, working({ detail: "Applying the answer" }), T0 + 1_000);
    expect(resumed?.expanded).toBe(false);
    expect(resumed?.reason).toBeNull();
    expect(resumed?.autoCollapseAt).toBeNull();
  });

  it("lets a tap collapse and pin a wait, keeping later events closed for that turn", () => {
    const opened = activity(null, waiting(), T0);
    const collapsed = toggle(opened, T0 + 500);
    expect(collapsed).toMatchObject({ expanded: false, pinned: "collapsed", autoCollapseAt: null });

    const changed = activity(collapsed, waiting({ reason: "approval", detail: "Send the email" }), T0 + 1_000);
    expect(changed).toMatchObject({
      expanded: false,
      pinned: "collapsed",
      reason: "approval",
      detail: "Send the email",
    });
    expect(nextCutoutIslandTimer(changed)).toBeNull();
  });

  it("re-opens for a new turn after the previous turn was pinned collapsed", () => {
    const start = activity(null, waiting(), T0);
    const collapsed = toggle(start, T0 + 100);
    const nextTurn = activity(collapsed, working({ turnId: "turn-2", detail: "Starting over" }), T0 + 1_000);
    expect(nextTurn?.expanded).toBe(true);
    expect(nextTurn?.pinned).toBeNull();
    expect(nextTurn?.autoCollapseAt).toBe(T0 + 1_000 + CUTOUT_ISLAND_EVENT_HOLD_MS);
  });

  it("lets a tap pin the expanded panel open through events and wait changes", () => {
    const start = activity(null, working(), T0);
    const pinned = toggle(start, T0 + 100);
    expect(pinned).toMatchObject({ expanded: true, pinned: "expanded", autoCollapseAt: null });

    const event = activity(pinned, working({ detail: "Running tests" }), T0 + 200);
    expect(event).toMatchObject({ expanded: true, pinned: "expanded", detail: "Running tests" });
    expect(event?.autoCollapseAt).toBeNull();

    const wait = activity(event, waiting(), T0 + 300);
    expect(wait).toMatchObject({ expanded: true, pinned: "expanded", phase: "waiting" });
    expect(wait?.autoCollapseAt).toBeNull();

    const resumed = activity(wait, working(), T0 + 400);
    expect(resumed).toMatchObject({ expanded: true, pinned: "expanded", phase: "working" });
    expect(tick(resumed, T0 + 100_000)?.expanded).toBe(true);
  });

  it("toggles an auto-expanded event closed and then open again", () => {
    const auto = activity(null, waiting(), T0);
    const closed = toggle(auto, T0 + 500);
    expect(closed).toMatchObject({ expanded: false, pinned: "collapsed", autoCollapseAt: null });
    const reopened = toggle(closed, T0 + 900);
    expect(reopened).toMatchObject({ expanded: true, pinned: "expanded", autoCollapseAt: null });
    expect(nextCutoutIslandTimer(reopened)).toBeNull();
  });

  it("shows finished briefly, collapses, then hides", () => {
    const active = activity(null, working(), T0);
    const done = activity(active, null, T0 + 2_000);
    expect(done).toMatchObject({
      phase: "done",
      detail: null,
      reason: null,
      expanded: true,
      pinned: null,
      autoCollapseAt: T0 + 2_000 + CUTOUT_ISLAND_DONE_COLLAPSE_MS,
      hideAt: T0 + 2_000 + CUTOUT_ISLAND_DONE_HIDE_MS,
    });
    expect(nextCutoutIslandTimer(done)).toBe(T0 + 2_000 + CUTOUT_ISLAND_DONE_COLLAPSE_MS);
    const collapsed = tick(done, T0 + 2_000 + CUTOUT_ISLAND_DONE_COLLAPSE_MS);
    expect(collapsed?.expanded).toBe(false);
    expect(collapsed?.phase).toBe("done");
    expect(nextCutoutIslandTimer(collapsed)).toBe(T0 + 2_000 + CUTOUT_ISLAND_DONE_HIDE_MS);
    expect(tick(collapsed, T0 + 2_000 + CUTOUT_ISLAND_DONE_HIDE_MS - 1)).toBe(collapsed);
    expect(tick(collapsed, T0 + 2_000 + CUTOUT_ISLAND_DONE_HIDE_MS)).toBeNull();
  });

  it("does not start a finish timer for an agent that was never shown", () => {
    expect(activity(null, null, T0)).toBeNull();
  });

  it("shows a new turn that starts before the finished panel disappears", () => {
    const done = activity(activity(null, working(), T0), null, T0 + 2_000);
    const restarted = activity(done, working({ turnId: "turn-2", detail: "Next task" }), T0 + 3_000);
    expect(restarted).toMatchObject({
      phase: "working",
      turnId: "turn-2",
      detail: "Next task",
      expanded: true,
      hideAt: null,
    });
    expect(restarted?.autoCollapseAt).toBe(T0 + 3_000 + CUTOUT_ISLAND_EVENT_HOLD_MS);
  });

  it("switches to another agent without carrying the old pin", () => {
    const first = toggle(activity(null, working(), T0), T0 + 100);
    const second = activity(first, working({ agentId: "agent-2", turnId: "turn-9" }), T0 + 200);
    expect(second).toMatchObject({
      agentId: "agent-2",
      expanded: false,
      pinned: null,
      autoCollapseAt: null,
    });
  });

  it("dismisses a finished panel on tap and resets on request", () => {
    const done = activity(activity(null, working(), T0), null, T0 + 2_000);
    expect(toggle(done, T0 + 2_100)).toBeNull();
    const active = activity(null, working(), T0);
    expect(reduceCutoutIsland(active, { type: "reset" })).toBeNull();
  });
});
