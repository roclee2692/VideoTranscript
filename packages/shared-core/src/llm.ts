export interface OptionalLlmConfig {
  baseUrl: string;
  apiKey: string;
  model: string;
}

export interface LlmRunResult {
  content: string;
  modelUsed: string;
  promptTokens: number;
  completionTokens: number;
}

function resolveChatUrl(baseUrl: string): string {
  const clean = baseUrl.trim().replace(/\/+$/, "");
  if (clean.endsWith("/chat/completions")) return clean;
  if (clean.includes("api.deepseek.com") && !clean.includes("/v1")) return `${clean}/chat/completions`;
  if (clean.includes("/v1") || clean.includes("/v3") || clean.includes("/compatible-mode")) return `${clean}/chat/completions`;
  return `${clean}/v1/chat/completions`;
}

export async function runOptionalLlmChat(
  config: OptionalLlmConfig,
  systemPrompt: string,
  userPrompt: string,
  signal?: AbortSignal,
): Promise<LlmRunResult> {
  if (!config.baseUrl.trim()) throw new Error("请填写 API Base URL");
  if (!config.model.trim()) throw new Error("请填写模型名称");
  if (!config.apiKey.trim() && !config.baseUrl.includes("localhost") && !config.baseUrl.includes("127.0.0.1")) {
    throw new Error("请填写 API Key（或直接使用免 API Key 的一键复制功能）");
  }

  const url = resolveChatUrl(config.baseUrl);
  const headers: Record<string, string> = { "Content-Type": "application/json" };
  if (config.apiKey.trim()) headers.Authorization = `Bearer ${config.apiKey.trim()}`;

  const resp = await fetch(url, {
    method: "POST",
    headers,
    signal,
    body: JSON.stringify({
      model: config.model.trim(),
      messages: [
        { role: "system", content: systemPrompt },
        { role: "user", content: userPrompt },
      ],
      temperature: 0.2,
      max_tokens: 4096,
    }),
  });

  const text = await resp.text();
  if (!resp.ok) {
    throw new Error(`模型服务返回 HTTP ${resp.status}：${text.slice(0, 180)}`);
  }
  const data = JSON.parse(text);
  const content = String(data?.choices?.[0]?.message?.content ?? "").trim();
  if (!content) throw new Error("模型返回了空内容，请重试或更换模型");
  return {
    content,
    modelUsed: String(data?.model ?? config.model),
    promptTokens: Number(data?.usage?.prompt_tokens ?? 0),
    completionTokens: Number(data?.usage?.completion_tokens ?? 0),
  };
}

export async function testOptionalLlmConnection(config: OptionalLlmConfig): Promise<string> {
  const res = await runOptionalLlmChat(config, "Reply with OK only.", "Ping");
  return `连接成功！模型：${res.modelUsed}（回复：${res.content.slice(0, 24)}）`;
}
