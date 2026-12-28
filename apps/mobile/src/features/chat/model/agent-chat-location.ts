import { isDynamicRecord, isString } from "@openbot/contracts/runtime-values";
import { accountScope } from "@/shared/lib/account-scope";
import * as LockedKeychain from "@/shared/lib/locked-keychain";

const PREFIX = "openbot.agent-location.v1.";

const cached = new Map<string, Record<string, string>>();

function storageKey(apiUrl: string, userId: string): string {
  return `${PREFIX}${accountScope(apiUrl, userId)}`;
}

function decode(value: string | null): Record<string, string> {
  if (!value) return {};
  try {
    const parsed = JSON.parse(value);
    if (!isDynamicRecord(parsed)) return {};
    return Object.fromEntries(
      Object.entries(parsed).filter((entry): entry is [string, string] => isString(entry[1]) && entry[1] !== ""),
    );
  } catch {
    return {};
  }
}

function locations(apiUrl: string, userId: string): Record<string, string> {
  const key = storageKey(apiUrl, userId);
  const known = cached.get(key);
  if (known) return known;
  const loaded = decode(LockedKeychain.getItem(key));
  cached.set(key, loaded);
  return loaded;
}

function field(serverId: string, agentId: string): string {
  return `${serverId}:${agentId}`;
}

/** The thread the agent was last open on, or null when its main chat was last open. */
export function lastAgentThread(apiUrl: string, userId: string, serverId: string, agentId: string): string | null {
  return locations(apiUrl, userId)[field(serverId, agentId)] ?? null;
}

export function rememberAgentLocation(
  apiUrl: string,
  userId: string,
  serverId: string,
  agentId: string,
  taskId: string | null,
): void {
  const key = storageKey(apiUrl, userId);
  const next = { ...locations(apiUrl, userId) };
  const name = field(serverId, agentId);
  if (taskId) next[name] = taskId;
  else delete next[name];
  cached.set(key, next);
  void LockedKeychain.setItemAsync(key, JSON.stringify(next)).catch(() => undefined);
}
