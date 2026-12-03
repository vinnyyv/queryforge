// One-to-one with the backend contract (ChatController / TraceService); do not rename fields casually.

export interface ChatRequest {
  question: string;
  conversationId?: string | null;
  /** data URI (data:image/png;base64,...) or plain base64 */
  image?: string | null;
}

/** SSE `step` event = backend AgentStep */
export interface AgentStep {
  round: number;
  type: 'route' | 'tool_call' | 'thought' | 'guardrail' | 'reflection' | string;
  name: string | null;
  input: string | null;
  output: string | null;
  error: boolean;
}

/** SSE `tool` event: a tool started running */
export interface ToolStartEvent {
  round: number;
  name: string;
  input: string;
}

/** SSE `done` event = backend StreamDone */
export interface StreamDone {
  conversationId: string;
  traceId: number | null;
  success: boolean;
  answer: string | null;
  sql: string | null;
  queryResult: string | null;
  chartOption: string | null;
}

/** SSE `error` event (classified by LlmErrors) */
export interface StreamError {
  code?: string;
  message: string;
  retryable?: boolean;
}

export interface StreamHandlers {
  meta?: (d: { conversationId: string }) => void;
  delta?: (d: { round: number; text: string }) => void;
  tool?: (d: ToolStartEvent) => void;
  step?: (d: AgentStep) => void;
  done?: (d: StreamDone) => void;
  error?: (d: StreamError) => void;
}

/** Shape of queryResult when execute_sql succeeds */
export interface QueryResult {
  rowCount: number;
  truncated: boolean;
  rows: Record<string, string | null>[];
}

export interface StepView {
  stepIndex: number;
  round: number;
  type: string;
  toolName: string | null;
  input: string | null;
  output: string | null;
  error: boolean;
}

export interface TraceView {
  id: number;
  conversationId: string;
  question: string;
  success: boolean;
  answer: string | null;
  finalSql: string | null;
  durationMs: number;
  createdAt: string;
  steps: StepView[];
}

export interface TraceSummary {
  id: number;
  conversationId: string;
  question: string;
  success: boolean;
  durationMs: number;
  createdAt: string;
  stepCount: number;
}
