import { router, useFocusEffect, useIsFocused, useLocalSearchParams } from "expo-router";
import { Typography } from "heroui-native";
import { useThemeColor } from "heroui-native/hooks";
import { useCallback, useEffect, useRef, useState } from "react";
import { Pressable, View } from "react-native";
import { useSafeAreaInsets } from "react-native-safe-area-context";
import { useMobileSession } from "@/features/auth/context/mobile-session-context";
import { MobileChatView } from "@/features/chat/components/agent-chat-view";
import { firstParam } from "@/features/chat/components/use-conversation-message";
import { useLeaveChat } from "@/features/chat/components/use-leave-chat";
import { useOpenAgentTaskList } from "@/features/chat/components/use-open-agent-tasks";
import { lastAgentThread, rememberAgentLocation } from "@/features/chat/model/agent-chat-location";
import { noteChatOpened } from "@/features/quick-actions/model/recent-agents";
import { useMobileWorkspaceSelector } from "@/features/workspace/context/mobile-workspace-context";
import { findChatAgent, sameAgentApartFromMessage } from "@/features/workspace/model/directory-agents";
import type { MobileAgent } from "@/features/workspace/model/workspace-types";
import { haptics } from "@/shared/lib/haptics";
import { useText } from "@/shared/lib/text";
import { MIRROR_IN_RTL } from "@/shared/lib/text-direction";
import { ArrowLeft } from "@/shared/ui/icons";

export function AgentChatScreen() {
  const { t } = useText();
  const leaveChat = useLeaveChat();
  const { session } = useMobileSession();
  const isFocused = useIsFocused();

  const { agentId, serverId, messageId, focusAt } = useLocalSearchParams<{
    agentId: string;
    serverId?: string;
    messageId?: string;
    focusAt?: string;
  }>();
  const foreground = useThemeColor("foreground");
  const insets = useSafeAreaInsets();
  const resolvedAgentId = firstParam(agentId);
  const resolvedServerId = firstParam(serverId);
  const resolvedMessageId = firstParam(messageId);
  const agent = useMobileWorkspaceSelector(
    (current) => findChatAgent(current.agents, resolvedAgentId, resolvedServerId, current.activeServer.id),
    sameChatAgent,
  );
  const openedAgentId = agent?.id;
  useFocusEffect(
    useCallback(() => {
      if (openedAgentId) noteChatOpened(openedAgentId);
    }, [openedAgentId]),
  );

  const agentKey = agent ? `${agent.serverId}:${agent.id}` : null;
  const agentServerId = agent?.serverId ?? "";
  const agentIdValue = agent?.id ?? "";
  const { tasks, settled, known } = useOpenAgentTaskList(agentServerId, agentIdValue);
  const explicitTarget = Boolean(resolvedMessageId || focusAt);
  const rememberedThread =
    agent && session && !explicitTarget
      ? lastAgentThread(session.apiUrl, session.user.id, agent.serverId, agent.id)
      : null;
  const rememberedExists = rememberedThread !== null && tasks.some((task) => task.id === rememberedThread);
  const [resolvedKey, setResolvedKey] = useState<string | null>(null);
  const [redirectingKey, setRedirectingKey] = useState<string | null>(null);
  const blurredRedirect = useRef(false);
  const apiUrl = session?.apiUrl ?? null;
  const userId = session?.user.id ?? null;

  // On a fresh open, go back to the thread this agent was last on. The thread is pushed on top of
  // the main chat, as if the user opened it from the thread menu, so Back lands on the main chat.
  useEffect(() => {
    if (!isFocused) {
      if (redirectingKey !== null) blurredRedirect.current = true;
      return;
    }
    if (!agent || apiUrl === null || userId === null || agentKey === null) return;
    if (redirectingKey === agentKey) {
      if (blurredRedirect.current) {
        // The user came back from the thread to the main chat, so main is now the last location.
        blurredRedirect.current = false;
        setRedirectingKey(null);
        rememberAgentLocation(apiUrl, userId, agent.serverId, agent.id, null);
      }
      return;
    }
    if (resolvedKey === agentKey) return;
    if (explicitTarget || rememberedThread === null) {
      setResolvedKey(agentKey);
      return;
    }
    if (!settled) return;
    if (rememberedExists) {
      setResolvedKey(agentKey);
      setRedirectingKey(agentKey);
      router.push({
        pathname: "/task/[taskId]",
        params: { serverId: agent.serverId, agentId: agent.id, taskId: rememberedThread },
      });
      return;
    }
    if (known) rememberAgentLocation(apiUrl, userId, agent.serverId, agent.id, null);
    setResolvedKey(agentKey);
  }, [
    isFocused,
    agent,
    apiUrl,
    userId,
    agentKey,
    resolvedKey,
    redirectingKey,
    explicitTarget,
    rememberedThread,
    rememberedExists,
    settled,
    known,
  ]);

  // Once this screen actually settles on the main chat, that is the agent's latest location.
  useEffect(() => {
    if (!isFocused || !agent || apiUrl === null || userId === null || agentKey === null) return;
    if (explicitTarget || resolvedKey !== agentKey || redirectingKey !== null) return;
    rememberAgentLocation(apiUrl, userId, agent.serverId, agent.id, null);
  }, [isFocused, agent, apiUrl, userId, agentKey, explicitTarget, resolvedKey, redirectingKey]);

  const resolvingThread =
    agent !== null &&
    !explicitTarget &&
    session != null &&
    (redirectingKey === agentKey || (rememberedThread !== null && resolvedKey !== agentKey));

  if (agent && !resolvingThread) {
    return (
      <MobileChatView
        key={`${agent.serverId}:${agent.id}:${resolvedMessageId ?? ""}:${focusAt ?? ""}`}
        agent={agent}
        focusMessageId={resolvedMessageId || undefined}
        onLeave={leaveChat}
      />
    );
  }

  if (resolvingThread) return <View className="flex-1 bg-background" />;

  return (
    <View
      className="flex-1 items-center justify-center gap-5 bg-background"
      style={{ paddingLeft: insets.left + 32, paddingRight: insets.right + 32 }}
    >
      <Typography.Heading type="h4" align="center">
        {t("mobile.chat.agentUnavailable.title")}
      </Typography.Heading>
      <Typography.Paragraph align="center" className="text-text-secondary">
        {t("mobile.chat.agentUnavailable.body")}
      </Typography.Paragraph>
      <Pressable
        accessibilityRole="button"
        className="min-h-12 flex-row items-center gap-2 rounded-full bg-control px-5"
        onPress={() => {
          void haptics.impact("soft");
          leaveChat();
        }}
      >
        <ArrowLeft color={String(foreground)} size={20} style={MIRROR_IN_RTL} />
        <Typography.Paragraph weight="semibold">{t("mobile.chat.agentUnavailable.goBack")}</Typography.Paragraph>
      </Pressable>
    </View>
  );
}

function sameChatAgent(previous: MobileAgent | undefined, next: MobileAgent | undefined): boolean {
  return previous !== undefined && next !== undefined && sameAgentApartFromMessage(previous, next);
}
