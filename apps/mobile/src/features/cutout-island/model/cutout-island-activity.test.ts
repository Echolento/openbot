import { describe, expect, it } from "vitest";
import type { MobileAgentActivities } from "../../workspace/model/agent-activity";
import type { MobileThreadWait } from "../../workspace/model/thread-waits";
import {
  type CutoutIslandAgent,
  selectCutoutIslandActivities,
  selectCutoutIslandActivity,
} from "./cutout-island-activity";

interface Agent extends CutoutIslandAgent {
  name: string;
}

const AGENTS: Agent[] = [
  { id: "a1", serverId: "s1", name: "Ada" },
  { id: "a2", serverId: "s2", name: "Grace" },
  { id: "a3", serverId: "s1", name: "Linus" },
];

const SERVERS = [
  { id: "s1", state: "online" as const, resuming: false },
  { id: "s2", state: "connecting" as const, resuming: true },
  { id: "s3", state: "offline" as const, resuming: false },
  { id: "s4", state: "connecting" as const, resuming: true },
];

function live(overrides: {
  activityByServer?: Record<string, MobileAgentActivities>;
  threadWaitsByServer?: Record<string, readonly MobileThreadWait[]>;
  workingAgentIdsByServer?: Record<string, readonly string[]>;
}) {
  return {
    activityByServer: overrides.activityByServer ?? {},
    threadWaitsByServer: overrides.threadWaitsByServer ?? {},
    workingAgentIdsByServer: overrides.workingAgentIdsByServer ?? {},
  };
}

describe("selectCutoutIslandActivity", () => {
  it("returns null when nothing is active or the only active server is offline", () => {
    expect(selectCutoutIslandActivity(AGENTS, SERVERS, live({}), undefined)).toBeNull();
    expect(
      selectCutoutIslandActivity(
        AGENTS,
        [{ id: "s1", state: "offline", resuming: false }],
        live({ workingAgentIdsByServer: { s1: ["a1"] } }),
        undefined,
      ),
    ).toBeNull();
  });

  it("reads activity details and turn id for a working agent", () => {
    const selected = selectCutoutIslandActivity(
      AGENTS,
      SERVERS,
      live({
        activityByServer: {
          s1: {
            a1: {
              turnId: "t1",
              phase: "working",
              detail: "  Running the tests  ",
              reason: "approval",
            },
          },
        },
      }),
      undefined,
    );
    expect(selected).toEqual({
      agent: AGENTS[0],
      phase: "working",
      turnId: "t1",
      detail: "Running the tests",
      reason: null,
    });
  });

  it("falls back to working agent ids when no activity entry exists", () => {
    const selected = selectCutoutIslandActivity(
      AGENTS,
      SERVERS,
      live({ workingAgentIdsByServer: { s1: ["a3"] } }),
      undefined,
    );
    expect(selected).toEqual({
      agent: AGENTS[2],
      phase: "working",
      turnId: null,
      detail: null,
      reason: null,
    });
  });

  it("includes resuming servers and ignores agents that are not in the directory", () => {
    const selected = selectCutoutIslandActivity(
      AGENTS,
      SERVERS,
      live({
        workingAgentIdsByServer: { s2: ["a2"], s3: ["a1"], s1: ["missing"] },
      }),
      undefined,
    );
    expect(selected?.agent.name).toBe("Grace");
    expect(selected?.phase).toBe("working");
  });

  it("promotes a working activity to waiting from thread waits and prefers the question text", () => {
    const selected = selectCutoutIslandActivity(
      AGENTS,
      SERVERS,
      live({
        activityByServer: {
          s1: { a1: { turnId: "t1", phase: "working", detail: "Searching", reason: undefined } },
        },
        threadWaitsByServer: {
          s1: [
            {
              requestId: "r1",
              agentId: "a1",
              threadId: "th1",
              turnId: "t1",
              reason: "question",
              task: false,
              questions: [
                {
                  id: "q1",
                  header: "Confirm",
                  question: "  Delete the old logs?  ",
                  isSecret: false,
                  options: null,
                },
              ],
            },
          ],
        },
      }),
      undefined,
    );
    expect(selected).toMatchObject({
      agent: AGENTS[0],
      phase: "waiting",
      turnId: "t1",
      reason: "question",
      detail: "Delete the old logs?",
    });
  });

  it("keeps earlier detail when a wait has no question text and prefers the higher-priority wait reason", () => {
    const selected = selectCutoutIslandActivity(
      AGENTS,
      SERVERS,
      live({
        activityByServer: {
          s1: { a1: { turnId: "t1", phase: "working", detail: "Running migration" } },
        },
        threadWaitsByServer: {
          s1: [
            {
              requestId: "r1",
              agentId: "a1",
              threadId: "th1",
              turnId: "t1",
              reason: "takeover",
              task: false,
            },
            {
              requestId: "r2",
              agentId: "a1",
              threadId: "th1",
              turnId: "t1",
              reason: "approval",
              task: false,
            },
          ],
        },
      }),
      undefined,
    );
    expect(selected).toMatchObject({
      phase: "waiting",
      reason: "approval",
      detail: "Running migration",
    });
  });

  it("prefers any waiting agent over working agents and ranks approval over takeover over question", () => {
    const selected = selectCutoutIslandActivity(
      AGENTS,
      SERVERS,
      live({
        workingAgentIdsByServer: { s2: ["a2"] },
        threadWaitsByServer: {
          s1: [
            {
              requestId: "r1",
              agentId: "a1",
              threadId: "th1",
              turnId: "t1",
              reason: "question",
              task: false,
            },
            {
              requestId: "r2",
              agentId: "a3",
              threadId: "th2",
              turnId: "t2",
              reason: "takeover",
              task: false,
            },
          ],
        },
      }),
      undefined,
    );
    expect(selected?.agent.name).toBe("Linus");
    expect(selected?.reason).toBe("takeover");
  });

  it("returns the shown agent when it is one of the active candidates", () => {
    const selected = selectCutoutIslandActivity(
      AGENTS,
      SERVERS,
      live({
        workingAgentIdsByServer: { s1: ["a1", "a3"], s2: ["a2"] },
      }),
      { agentId: "a3", serverId: "s1" },
    );
    expect(selected?.agent.name).toBe("Linus");
    expect(selected?.phase).toBe("working");
  });

  it("keeps shown agent priority within waits only when the shown agent is waiting", () => {
    const selected = selectCutoutIslandActivity(
      AGENTS,
      SERVERS,
      live({
        threadWaitsByServer: {
          s1: [
            {
              requestId: "r1",
              agentId: "a1",
              threadId: "th1",
              turnId: "t1",
              reason: "question",
              task: false,
            },
            {
              requestId: "r2",
              agentId: "a3",
              threadId: "th2",
              turnId: "t2",
              reason: "question",
              task: false,
            },
          ],
        },
      }),
      { agentId: "a3", serverId: "s1" },
    );
    expect(selected?.agent.name).toBe("Linus");

    const shownNotWaiting = selectCutoutIslandActivity(
      AGENTS,
      SERVERS,
      live({
        threadWaitsByServer: {
          s1: [
            {
              requestId: "r1",
              agentId: "a1",
              threadId: "th1",
              turnId: "t1",
              reason: "approval",
              task: false,
            },
          ],
        },
        workingAgentIdsByServer: { s2: ["a2"] },
      }),
      { agentId: "a2", serverId: "s2" },
    );
    expect(shownNotWaiting?.agent.name).toBe("Ada");
    expect(shownNotWaiting?.reason).toBe("approval");
  });

  it("matches a shown agent by id alone when the server id is missing", () => {
    const selected = selectCutoutIslandActivity(
      AGENTS,
      SERVERS,
      live({ workingAgentIdsByServer: { s1: ["a1"], s2: ["a2"] } }),
      { agentId: "a2", serverId: null },
    );
    expect(selected?.agent.name).toBe("Grace");
  });

  it("does not show an inactive shown agent over an active one", () => {
    const selected = selectCutoutIslandActivity(AGENTS, SERVERS, live({ workingAgentIdsByServer: { s1: ["a1"] } }), {
      agentId: "a3",
      serverId: "s1",
    });
    expect(selected?.agent.name).toBe("Ada");
  });

  it("returns every active agent so the island can list several at once", () => {
    const selected = selectCutoutIslandActivities(
      AGENTS,
      SERVERS,
      live({ workingAgentIdsByServer: { s1: ["a1", "a3"], s2: ["a2"] } }),
      undefined,
    );
    expect(selected.map((activity) => activity.agent.name)).toEqual(["Ada", "Linus", "Grace"]);
    expect(selected.every((activity) => activity.phase === "working")).toBe(true);
  });
});
