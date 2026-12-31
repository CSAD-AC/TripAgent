/** 工具调用记录（一次工具调用全生命周期） */
export interface ToolCallInfo {
  /** 后端 Spring AI 生成的 toolCall.id,用于并行模式下 tool_call ↔ tool_result 精确匹配 */
  toolCallId?: string
  toolName: string
  toolArguments?: string
  status: 'running' | 'success' | 'error'
  result?: string
  error?: string
}

/** 一轮迭代的完整内容：思考文字 + 该轮的工具调用 */
export interface StreamIteration {
  iteration: number
  text: string
  toolCalls: ToolCallInfo[]
}

/** 对话消息 */
export interface Message {
  id: string
  role: 'user' | 'assistant' | 'system'
  content: string
  /** SSE 流式事件类型（最终定型后的状态） */
  type?: 'thinking' | 'tool_call' | 'tool_result' | 'final'
  timestamp: number
  /** 结构化行程数据（从 markdown 解析） */
  itinerary?: Itinerary
  /** 本轮完整的工具调用记录（仅 assistant 消息最终态携带） */
  toolCalls?: ToolCallInfo[]
  /** 按迭代分段的完整内容（仅 assistant 消息最终态携带） */
  iterationData?: StreamIteration[]
  /** 最后迭代编号 */
  iterationCount?: number
  /** API 模式（react/graph）— 用于消息气泡标识 */
  apiMode?: ApiMode
  /** 错误标记 (true 表示流式过程发生不可恢复异常, ChatMessage 渲染红色边框) */
  error?: boolean
  /** 链路追踪 ID (仅 error=true 时携带, 用户报错反馈时用, #8 trace_id) */
  traceId?: string
  /** 纯记忆指令使用独立的任务标记，不渲染普通 assistant 气泡 */
  memoryCommand?: boolean
  /** 持久化的长期记忆变更记录，作为独立时间线项目渲染 */
  memoryEvent?: MemoryEventStatus
}

/** API 模式: react=ReAct 工具调用路径, graph=Graph 工作流路径, multi=Multi-Agent 主管调度路径 */
export type ApiMode = 'react' | 'graph' | 'multi'

/**
 * 模型信息(来自 GET /api/models)
 * 列表顺序即后端 app.models 配置顺序, 第一项为默认模型(deepseek 置顶)
 */
export interface ModelInfo {
  id: string
  provider: string
  model: string
  displayName: string
}

/** 当前登录用户 */
export interface AuthUser {
  id: string
  username: string
  displayName: string
}

/** 用户长期记忆 */
export interface UserMemory {
  id: string
  memoryType: string
  key?: string
  label: string
  value: string
  content?: string
  confidence?: number
  importance?: number
  status?: string
  sourceConversationId?: string
  extractorVersion?: string
  updatedAt: string
}

/** 单条记忆修订记录 */
export interface MemoryRevision {
  id: string
  memoryItemId: string
  operation: string
  previousValue?: string | null
  newValue?: string | null
  reason?: string | null
  createdAt: string
}

export type MemoryBlockType = 'profile' | 'event'

export interface MemoryPrompt {
  content: string
  charCount: number
  maxChars: number
  version: number
  updatedAt: string
}

export interface MemoryBlock {
  type: MemoryBlockType
  content: string
  charCount: number
  maxChars: number
  version: number
  changeSource: 'INIT' | 'KEYWORD' | 'AUTO_CONSOLIDATION' | 'DAILY' | 'MANUAL'
  changedAt?: string
  updatedAt: string
  generatedEdited: boolean
}

export interface MemoryBlockRevision {
  id: string
  blockType: string
  oldContent?: string | null
  newContent: string
  changeSource: string
  createdAt: string
}

export interface MemoryEventStatus {
  id: string
  conversationId?: string | null
  source: string
  eventStatus: 'PENDING' | 'PROCESSING' | 'DONE' | 'FAILED'
  resultStatus?: 'UPDATED' | 'NO_CHANGE' | 'FAILED' | null
  content?: string | null
  candidateJson?: string | null
  resultJson?: string | null
  errorMessage?: string | null
  createdAt: string
  processedAt?: string | null
}

/** SWV 工作流 6 节点（Graph 模式专用） */
export type WorkflowNode =
  | 'manager'
  | 'route'
  | 'itinerary'
  | 'budget'
  | 'validation'
  | 'report'

export const WORKFLOW_STEPS: { node: WorkflowNode; label: string }[] = [
  { node: 'manager', label: '主管' },
  { node: 'route', label: '路线' },
  { node: 'itinerary', label: '行程' },
  { node: 'budget', label: '预算' },
  { node: 'validation', label: '校验' },
  { node: 'report', label: '报告' },
]

/** 结构化行程 */
export interface Itinerary {
  destination: string
  days: number
  budget?: string
  dayPlans: DayPlan[]
  route?: RouteInfo
  recommendations?: Recommendation[]
}

export interface DayPlan {
  day: number
  date?: string
  weather?: string
  morning: string[]
  afternoon: string[]
  evening: string[]
}

export interface RouteInfo {
  origin: string
  destination: string
  options: {
    mode: string
    duration: string
    cost: string
    details: string
  }[]
}

export interface Recommendation {
  name: string
  type: 'attraction' | 'food' | 'itinerary'
  description: string
}

/** 对话会话（匹配后端 ConversationVO） */
export interface Conversation {
  id: string
  title: string
  mode: string
  messageCount: number
  firstMessage: string
  createdAt: string
  updatedAt: string
}

/** 对话详情（匹配后端 ConversationDetailVO） */
export interface ConversationDetail {
  id: string
  title: string
  mode: string
  status: string
  messageCount: number
  model: string
  firstMessage: string
  messages: HistoryMessage[]
  createdAt: string
  updatedAt: string
}

/** 后端消息 VO（匹配 MessageVO） */
export interface HistoryMessage {
  id: number
  role: string
  content: string
  model: string | null
  tokenCount: number | null
  traceId: string | null
  sequenceNum: number
  metadata: string | null  // JSON: tool_calls / tool_responses
  createdAt: string
}

/** 知识库文档（匹配后端 KnowledgeDocVO） */
export interface KnowledgeDoc {
  id: string
  title: string
  /** 来源类型: manual=手工 / self_precip=自沉淀 / graph_report=规划报告 / seed=内置 / url=网页 */
  sourceType?: string
  sourceRef?: string
  /** 处理状态: pending=待处理 / indexed=已索引 / failed=失败 */
  status?: string
  /** 拆分后的 chunk 数量 */
  chunkCount?: number
  /** 失败原因 */
  errorMsg?: string
  createdAt?: string
}

/** 知识库文档分页结果 */
export interface KnowledgeDocPage {
  total?: number
  items: KnowledgeDoc[]
}

/** 上传文档结果 */
export interface UploadDocResult {
  docId: string
  status: string
}

/** 全量重建索引结果 */
export interface ReindexResult {
  status: string
  total?: number
  success: number
  failed: number
}

/** 知识库统计（匹配后端 KnowledgeStats） */
export interface KnowledgeStats {
  /** 文档总数(不含已删除) */
  docTotal: number
  /** 分块总数 */
  chunkTotal: number
  /** 按索引状态分组计数 */
  docByStatus?: Record<string, number>
  /** 按来源类型分组计数 */
  docBySourceType?: Record<string, number>
}

/** 知识分块（匹配后端 KnowledgeChunkVO，用于阅读文档内容） */
export interface KnowledgeChunk {
  id: string
  seq?: number
  content: string
  destination?: string
  theme?: string
}

/** 分页结果（匹配后端 PageResult） */
export interface PageResult<T> {
  data: T[]
  total: number
  page: number
  size: number
}

/** 通用 API 响应（匹配后端 Result） */
export interface ApiResult<T> {
  code: number
  message: string
  data: T
}

/** API 请求 */
export interface ChatRequest {
  /** 后端权威生成;前端不带表示新会话,带表示续聊(UUID 格式) */
  conversationId?: string
  message: string
  /** 已有计划 ID（仅 Graph 模式） */
  planId?: string
  /** 超能模式: true 时 ReAct 迭代轮次无限制(仅 ReAct 路径生效, 默认关闭) */
  superMode?: boolean
}

/** API 响应（同步） */
export interface ChatResponse {
  answer: string
  conversationId: string
  displayStatus: string
  durationMs: number
}

/** 反问选项 */
export interface ClarificationOption {
  label: string
  value: string
}

/** 等待回答的反问 */
export interface PendingClarification {
  questionId: string
  conversationId: string
  question: string
  options: ClarificationOption[]
  allowCustom: boolean
}

/** SSE 事件数据类型(全流程流式协议) */
export interface SSEEvent {
  type:
    | 'thinking_token'
    | 'tool_call_start'
    | 'tool_call'
    | 'tool_result'
    | 'tool_error'
    | 'iteration_separator'
    | 'final'
    | 'error'
    | 'session_init'
    | 'heartbeat'
    | 'clarification_request'
    // Graph 工作流事件
    | 'graph_topology'
    | 'node_status'
    | 'node_progress'
    | 'node_data'
    | 'node_error'
    | 'graph_iteration'
    | 'branch_taken'
    | 'node_reused'
    | 'artifact_saved'
    | 'impact_preview'
    | 'fact_status'
    | 'evidence_warning'
    | 'run_forked'
    | 'plan_version_created'
  content?: string
  toolName?: string
  toolArguments?: string
  toolResult?: string
  /** 工具调用 ID (tool_call/tool_result/tool_error) — 用于并行模式下匹配具体调用 */
  toolCallId?: string
  conversationId?: string
  durationMs?: number
  iterationInfo?: string
  /** 链路追踪 ID (trace_id 优化 #8) -- session_init 携带, 前端展示在错误页 */
  traceId?: string
  /** 反问事件专属 */
  questionId?: string
  allowCustom?: boolean
  // ============ Graph 流可视化字段 ============
  /** 节点名称（node_status / node_progress / node_data） */
  node?: string
  /** 节点状态（node_status: queued / running / done / error / skipped） */
  nodeStatus?: string
  /** 数据类型（node_data: constraints / route / dayplans / budget / validation / report / decision） */
  dataType?: string
  /** 复杂数据负载（node_data / graph_topology） */
  data?: Record<string, unknown>
  /** 进度子类型（node_progress: thinking_start / thinking_token / tool_call / tool_result / final / error / node_status / branch） */
  progressType?: string
  /** 子代理内部迭代序号（node_progress, 方案 C 透明化扩展） */
  subIteration?: number
  /** 当前迭代次数（graph_iteration） */
  iterationCount?: number
  /** 最大迭代次数（graph_iteration） */
  maxIterations?: number
  /** 条件边标签（branch_taken: passed / failed / confirmed 等） */
  condition?: string
  /** 起始节点（branch_taken） */
  from?: string
  /** 目标节点（branch_taken） */
  to?: string
  /** Graph 运行/计划/事件定位 */
  runId?: string
  planId?: string
  seq?: number
  artifactId?: string
  contentHash?: string
  reused?: boolean
}

/** 拓扑定义中的节点 */
export interface TopologyNode {
  id: string
  label: string
  type: string
  description: string
  version?: string
  cacheable?: boolean
  reads?: string[]
  writes?: string[]
}

/** 拓扑定义中的边 */
export interface TopologyEdge {
  from: string
  to: string
  label: string
  conditions: string[]
}

/** 节点输出数据 */
export interface NodeDataPayload {
  node: string
  dataType: string
  data: Record<string, unknown>
}

/** 节点实时进度条目(LLM 思考片段 / 工具调用中间结果) */
export interface NodeProgressEntry {
  /** 方案 C 语义: thinking_start / thinking_token / tool_call / tool_result / final / error / node_status / branch */
  progressType: 'thinking' | 'tool_call' | 'tool_result' | 'thinking_start' | 'thinking_token' | 'final' | 'error' | 'node_status' | 'branch' | string
  content: string
  timestamp: number
  /** 子代理内部迭代序号(方案 C) */
  subIteration?: number
}

/** Graph 流式执行追踪(用于 GraphFlow 组件) */
export interface GraphTrace {
  /** 当前正在执行的节点 */
  currentNode: string | null
  /** 已完成的节点列表（按完成顺序） */
  completedNodes: string[]
  /** 路由序列（用于可视化流向） */
  branches: { from: string; to: string; condition?: string }[]
  /** 警告信息 */
  warnings: string[]
  // ============ 新协议字段 ============
  /** Graph 拓扑定义（从 graph_topology 事件获取） */
  topology?: {
    nodes: TopologyNode[]
    edges: TopologyEdge[]
    startNode: string
    endNode: string
  }
  /** 节点状态映射（nodeId → status） */
  nodeStatusMap?: Record<string, string>
  /** 节点数据映射（nodeId → NodeDataPayload） */
  nodeDataMap?: Record<string, NodeDataPayload>
  /** 节点进度映射（nodeId → NodeProgressEntry[]）,由 node_progress 事件累积 */
  nodeProgressMap?: Record<string, NodeProgressEntry[]>
  /** 当前迭代次数 */
  iterationCount?: number
  /** 最大迭代次数 */
  maxIterations?: number
  /** 迭代回退原因 */
  iterationReason?: string
  runId?: string
  planId?: string
  lastSeq?: number
  nodeRuns?: Record<string, NodeRunState>
  evidenceWarnings?: string[]
  impact?: GraphImpactPreview
}

export interface NodeRunState {
  status: 'running' | 'done' | 'reused' | 'rerun' | 'blocked' | 'error'
  artifactId?: string
  contentHash?: string
  reusedFrom?: string
  version?: string
}

export type GraphMutationType =
  | 'UPDATE_CONSTRAINT'
  | 'LOCK_ENTITY'
  | 'UNLOCK_ENTITY'
  | 'REMOVE_ENTITY'
  | 'REPLACE_ENTITY'
  | 'REFRESH_FACT'

export interface GraphMutation {
  type: GraphMutationType
  targetEntityId?: string
  changes: Record<string, unknown>
  reason?: string
}

export interface GraphImpactNode {
  nodeId: string
  status: 'REUSE' | 'RERUN' | 'BLOCKED'
  reasons: string[]
  sourceArtifactId?: string
  estimatedCalls: number
}

export interface GraphImpactPreview {
  previewToken: string
  baseRunId: string
  basePlanVersionId?: string
  graphVersion: string
  blocked: boolean
  estimatedCalls: number
  expiresAt: string
  nodes: GraphImpactNode[]
}

export interface GraphRunDetail {
  runId: string
  planId: string
  basePlanVersionId?: string
  parentRunId?: string
  conversationId?: string
  purpose: string
  status: string
  graphVersion: string
  createdAt: string
  finishedAt?: string
  nodes: Array<Record<string, unknown>>
}

export interface GraphDiff {
  leftRunId: string
  rightRunId: string
  equal: boolean
  constraints: Record<string, unknown>
  route: Record<string, unknown>
  itinerary: Record<string, unknown>
  budget: Record<string, unknown>
  validation: Record<string, unknown>
  callStats: Record<string, unknown>
}

export interface FactRecord {
  id: string
  logicalKey: string
  version: number
  factKind: string
  scope: Record<string, unknown>
  value: unknown
  sourceType: string
  sourceRef: string
  fetchedAt: string
  validUntil?: string | null
  validityStatus: 'fresh' | 'stale' | 'conflicting' | 'unavailable'
  confidence: 'verified' | 'estimated' | 'unknown'
  supersedesFactId?: string | null
  createdAt: string
}

export interface TripActivity {
  activityId: string
  name: string
  type: string
  durationMin?: number
  cost?: number
  note?: string
  locked: boolean
  origin: string
  estimated: boolean
  tags: string[]
}

export interface TripDay {
  dayId: string
  dayIndex: number
  date?: string
  weather?: string
  dining?: string
  accommodation?: string
  activities: TripActivity[]
}

export interface TripLeg {
  routeSegmentId: string
  mode: string
  from: string
  to: string
  cost?: number
  durationMin?: number
  description?: string
  locked: boolean
  origin: string
  estimated: boolean
  tags: string[]
}

export interface TripConflict {
  code: string
  severity: 'error' | 'warning' | 'info'
  entityId: string
  message: string
}

export interface TripGraphProjection {
  planVersionId: string
  planId: string
  createdByRunId?: string
  versionNo: number
  status: string
  constraints: Array<{ field: string; value: unknown; sourceNode: string }>
  days: TripDay[]
  legs: TripLeg[]
  budget: Record<string, unknown>
  validation: Record<string, unknown>
  evidence: Array<Record<string, unknown>>
  conflicts: TripConflict[]
  summary: Record<string, unknown>
}
