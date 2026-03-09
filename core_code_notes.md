# SuperBizAgent

### 知识库agent

**VectorIndexService.java：**

VectorIndexService = “把本地文件 → 切成小块 → 生成向量 → 存进 Milvus 向量数据库” 的完整入库服务

函数：

1. IndexingResult **indexDirectory**(String directoryPath)：索引目录下的所有文件

   使用指定目录或默认上传目录，遍历目录下所有支持的文件，逐个索引**indexSingleFile**，返回索引结果，包括成功和失败的文件列表，总耗时等信息

2. void **indexSingleFile**(String filePath)：索引单个文件

   读取文件内容，删除旧数据（如有**deleteExistingData**），分片（**chunkService.chunkDocument**），为每个分片生成向量(**mbeddingService.generateEmbedding**)，构造元数据（**buildMetadata**），插入 Milvus（**insertToMilvus**）

3. void **deleteExistingData**(String filePath)：删除文件的旧数据（根据 metadata._source）

   构建删除表达式：metadata["_source"] == "xxx"，确保 collection 已加载（删除操作需要集合已加载），构建删除参数并删除

4. Map<String, Object> **buildMetadata**(String filePath, DocumentChunk chunk, int totalChunks)：构建元数据（包含文件信息）

   包括 _source（文件路径）、_extension（文件扩展名）、_file_name（文件名）、chunkIndex、totalChunks、title（如有）

5. void **insertToMilvus**(String content, List<Float> vector, Map<String, Object> metadata, int chunkIndex)：插入向量到 Milvus

   使用UUID利用_source和分片索引chunkIndex生成唯一ID，确保同一文件的同一分片不会重复插入，构建id，content，vector，metadata（json）四个字段并插入到数据库Milvus

**DocumentChunkService.java：**

DocumentChunkService = 把一整篇长文档，切成很多“语义尽量完整 + 长度合适 + 有上下文重叠”的小片段（chunk）

1. List<DocumentChunk> **chunkDocument**(String content, String filePath)：优先按照标题、段落边界进行分割，保持语义完整性

   首先按标题分割（**splitByHeadings**）为sections，然后对每一个section再细分（**chunkSection**）为多个chunk

2. List<Section> **splitByHeadings**(String content)：按照Markdown标题分割文档

   用正则找所有标题行（#，##，###...），每遇到一个新标题:把上一个标题到现在这段内容存成一个 Section，最后再补一个 Section，如果压根没有标题：整篇文档当成一个 Section

3. List<DocumentChunk> **chunkSection**(Section section, int startChunkIndex)：对单个章节进行分片

   如果章节内容小于最大尺寸，直接作为一个分片，否则就按一个段落去分片（**splitByParagraphs**）如果当前分片加上新段落超过最大尺寸，就保存当前切片，对于对段落边界进行切分的地方，还会**Overlap**，从上一个 chunk 末尾截一小段，作为下一个 chunk 的开头，然后保存最后一个切片

4. List<String> **splitByParagraphs**(String content)：按双换行符分割段落

5. String **getOverlapText**(String text)：获取重叠文本，从文本末尾提取指定长度的内容作为下一个分片的开头

   从 chunk 末尾截一小段，如果这一小段末尾存在。？！就从这里开始截断，如果找到上述橘子边界且位置大于重叠长度的一半，则截断，否则直接返回overlap

**VectorEmbeddingService.java:**

VectorEmbeddingService = 一个“把文本送给阿里云通义千问的 Embedding 模型，拿回向量”的服务封装类。

1. init初始化：设置并验证 API Key

2. List<Float> **generateEmbedding**(String content)：调用阿里云 DashScope Text Embedding API，生成向量嵌入

   构造请求参数，调用阿里云API，**getFloats**获得向量并返回

3. List<Float> **getFloats**(TextEmbeddingResult result)：把 SDK 返回结构 → 你真正要的向量

   只取第一个文本的向量，然后double类型转换为float

4. List<List<Float>> **generateEmbeddings**(List<String> contents)：批量生成向量嵌入

5. List<Float> **generateQueryVector**(String query)：调用**generateEmbedding**生成查询文本向量

6. float **calculateCosineSimilarity**(List<Float> vector1, List<Float> vector2)：计算两个向量的余弦相似度

**VectorSearchService.java:**

VectorSearchService = 把“用户问题”转成向量，然后去 Milvus 里找最相似的文档分片（chunk）。

1. List<SearchResult> **searchSimilarDocuments**(String query, int topK) ：混合检索，返回 topK 结果

   生成 query embedding，执行 dense 向量检索 + sparse BM25 检索两路召回，使用 RRF 融合排序，最终返回 topK SearchResult（id，content，score，metadata）



**FileUploadController.java**：

文件上传接口：POST  /api/upload (multipart / form-data)

首先校验，文件/文件名不能为空，文件后缀格式校验，然后将用户上传的文件（基于文件名去重）保存到本地（uploads），调用VectorIndexService.**indexSingleFile**对文件索引存储，最后构造返回结构体返回请求

### 对话agent

**ChatService.java:** LLM + ReAct Agent 的装配工厂 + 公共工具箱，注入InternalDocsTools（内部文档查询工具），DateTimeTools（查询时间工具），QueryMetricsTools（告警查询工具），QueryLogsTools（日志查询工具）工具类

1. DashScopeApi createDashScopeApi() 创建DashScope API实例

2. createChatModel 创建ChatModel，包含模型对象和默认推理参数（temperature（随机性），maxToken，topP（多样性））

3. createStandardChatModel，创建标准对话ChatModel，返回createChatModel(dashScopeApi, 0.7, 2000, 0.9)，默认模型（参数）

4. String buildSystemPrompt(List<Map<String, String>> history, String ragContext) ：构建系统提示词，包含历史消息列表 + 预召回上下文

   固定的工具使用说明（时间查询、查询内部文档，告警信息...），如有预召回结果则插入到 system prompt（--- 预召回参考资料 --- ... --- 预召回参考资料结束 ---），并明确约束“回答应基于检索证据，不足则调用工具补充”，然后把历史对话塞进去（--- 对话历史 ---    用户: xxx   助手: yyy   --- 对话历史结束 ---），最后一句指令（请基于以上对话历史，回答用户的新问题。）

   生成回答阶段目标：让模型“有据可依”，把证据转成可执行回答；生成侧先通过 RagService 进行预召回并注入 system prompt，同时保留工具调用检索作为兜底，在 system prompt 中约束“回答应基于检索证据”，降低幻觉。

5. Object[] buildMethodToolsArray()：日志查询这里可使用Mock模式或MCP模式（不含QueryLogsTools，则由MCP提供日志查询功能）

6. ToolCallback[] getToolCallbacks()：获取工具回调列表，**mcp服务**提供的远程工具

7. void logAvailableTools() ：记录可用工具列表：mcp服务提供的工具

8. ReactAgent createReactAgent(DashScopeChatModel chatModel, String systemPrompt)：创建ReactAgent

   包含name，model，systemprompt，methodTools（本地工具），tools（远程MCP工具即腾讯云CLS日志查询工具）

9. String executeChat(ReactAgent agent, String question)：执行ReactAgent对话（非流式）

10. String summarizeHistory(List<Map<String, String>> history)：对话摘要服务（单独的 summarizer ReactAgent，禁止工具调用）

**ChatController.java:**

整个 AI 系统的统一入口层（API Gateway）

1. 接口 /api/chat：快速对话接口，直接返回完整结果，非流式输出

   首先校验问题内容是否为空，然后获取或创建会话 **getOrCreateSession**，获取会话中的历史消息**getHistory**，先走 **ragService.retrieveContext** 进行预召回并构建上下文，再调用 chatservice 里 **createDashScopeApi**（创建 Dash Scope API）、**createStandardChatModel**（构建 chatmodel）、**logAvailableTools**（记录可用工具）、**buildSystemPrompt(history, ragContext)**（构建系统提示词包含历史消息 + 预召回上下文）、**createReactAgent**（创建 ReactAgent）、**executeChat**（执行对话）构建 LLM+Agent 并执行对话，然后更新会话历史**addMessage**

2. 接口 /api/chat/clear 清空会话历史

​	根据会话ID清空历史**clearHistory**

3. 接口 /api/chat_stream：ReactAgent 对话接口（SSE 流式模式，支持多轮对话，支持自动工具调用，例如获取当前时间，查询日志，告警等）支持 session 管理，保留对话历史

   流式对话的核心是SSE，首先我们创建 sse 客户端，并在独立线程中先执行预召回 **ragService.retrieveContext**，构建 system prompt 后创建 ReactAgent，使用 agent.stream() 进行流式对话，订阅流式输出，处理增量内容（逐步显示，实时发送到前端）、错误和完成事件（完成并更新会话历史）

4. 接口 /api/ai_ops：AI 智能运维接口（SSE 流式模式）- 自动分析告警并生成运维报告，无需用户输入，自动执行告警分析流程

   10分钟超时，通过 SSE 流式方式，一键触发`规划 → 执行 → 再规划 → 报告生成` 的闭环流程，自动将告警转化为结构化《告警分析报告》。  用到AiOpsService里面的方法

5. 接口 /api/chat/session/{sessionId}：获取会话信息

   根据会话ID获取会话的基本信息，如消息对数、创建时间等

6. SessionInfo getOrCreateSession(String sessionId)：获取或创建会话

   如果 sessionId 为空则创建新的会话 ID，否则获取已有会话

7. 内部类SessionInfo
   1. addMessage：添加一对消息（用户问题 + AI回复），自动清理：保持最多 MAX_WINDOW_SIZE（当前为 10）对消息；摘要进行中时暂停裁剪，避免误删新消息
   2. getHistory：获取历史消息时加锁，返回副本，避免并发修改
   3. clearHistory：加锁清空历史消息
   4. getMessagePairCount：获取当前消息对数
   5. tryStartSummarize / snapshotFirstNPairs / replaceHistoryWithSummary：摘要逻辑
      - 达到 SUMMARY_TRIGGER_PAIRS（5）触发
      - 摘要最旧的 SUMMARY_TARGET_PAIRS（5）对消息
      - 删除被摘要的旧消息，在最前面插入一对摘要消息（user:【对话摘要】 + assistant: summary），保留未摘要尾部消息

### 运维agent

**AiOpsService.java：**实现了一个**多 Agent 协作的自动化运维分析系统**：用 3 个 Agent（Planner / Executor / Supervisor），通过 **规划 → 执行 → 再规划 → 输出报告** 的闭环，自动把告警 → 证据 → 根因 → 处理建议 → 报告 全走完。   注入了四个工具

1. Optional<OverAllState> executeAiOpsAnalysis(DashScopeChatModel chatModel, ToolCallback[] toolCallbacks) ：执行AI Ops告警分析流程

   构建Planner（**buildPlannerAgent**）和Executer Agent（**buildExecutorAgent**），构建Supervisor Agent（调度Planner和Executor——子Agent，包含prompt（**buildSupervisorSystemPrompt**）），然后给Supervisor一个总任务taskPrompt“你是企业级 SRE ... 输出《告警分析报告》..."，Supervisor 开始循环调度：Planner → Executor → Planner → Executor → … → FINISH   所有中间状态都存进：`OverAllState`

​	<img src="/Users/zhaoyisen/java_learn/project/SuperBizAgent-release-2026-01-02/core_code_notes.assets/image-20260125194444238.png" alt="image-20260125194444238" style="zoom:50%;" />

2. Optional<String> extractFinalReport(OverAllState state)：从执行结果中提取最终报告文本
3. ReactAgent buildPlannerAgent(DashScopeChatModel chatModel, ToolCallback[] toolCallbacks)：构建Planner Agent
4. ReactAgent buildExecutorAgent(DashScopeChatModel chatModel, ToolCallback[] toolCallbacks)：构建Executor Agent
5. Object[] buildMethodToolsArray()：动态构建方法工具数组
6. String buildPlannerPrompt(): 提示词
7. String buildExecutorPrompt(): 提示词
8. String buildSupervisorSystemPrompt(): 提示词



### Tool 与 MCP 设计

#### 对话Agent

核心需求：智能问答交互

所需工具query_internal_docs：该工具基于RAG召回技术，能从向量数据库中快速匹配与问题相关的知识片段。支撑知识检索，回答 API鉴权失败怎么办 等问题时，直接定位文档关键片段

#### 运维Agent

核心需求：自动告警响应、日志/监控联动排查、故障根因分析。 

所需工具：

•query_prometheus_alerts：实时获取告警详情

•query_log：通过腾讯云CLS MCP实现自然语言日志检索（如 服务下线前5分钟错误日志 ）

•get_current_time：实时获取当前时间

•query_internal_docs：补充运维经验（如故障处理步骤），形成完整排查闭环

总结：四个工具覆盖所有Agent需求，其中query_internal_docs是通用支撑工具，其他工具聚焦运维Agent的故障排查场景。  

#### 核心 Tool 设计

**query_prometheus_alerts：告警数据精准提取**

功能定位：实时获取 Prometheus 告警信息，为大模型提供故障诊断的第一手数据。  

实现细节：

•API 对接：调用 Prometheus 官方告警查询接口 GET /api/v1/alerts。  

•数据提取逻辑：从 JSON 响应中解析关键字段，结构化输出给大模型：  

​	◦alertname：告警名称（如 服务下线 ），来自 labels.alertname；  

​	◦description：告警详情（如 广告微服务下线 ），来自 annotations.description；  

​	◦activeAt：告警触发时间（如 2025-10-29T08:48:42Z ），直接提取 activeAt 字段。  

核心优势：实时性强，能快速获取故障诊断的起点数据。  

**query_internal_docs：知识库精准召回**

功能定位：检索内部文档（如故障处理手册），为所有Agent提供精准的知识片段检索服务。  

实现细节：

•文档存储：采用向量数据库存储文档，支持语义相似度检索；  

•调用触发：当大模型判断需要背景知识时（如 服务下线的处理步骤 ），自动调用该工具，传入关键词（如 服务下线 处理步骤 ），返回Top N相关文档片段。  

核心优势：避免大模型 幻觉 ，答案严格基于检索到的事实性内容。

**get_current_time：时间感知能力补充**

功能定位：解决大模型 时间失忆 问题，为Agent提供实时时间信息，辅助时间维度的计算（如告警持续时长计算）。  

实现细节：

•极简接口：极简接口返回多格式时间（秒/毫秒级时间戳、YYYY-MM-DD HH:MM:SS字符串），Agent自动前置调用需时间参数的场景。

•调用时机：当工具需要时间参数时（如 查询过去1小时的告警 ），Agent 自动前置调用该工具。 

核心优势：轻量高效，支撑运维Agent的时间校准需求。

#### MCP集成

**query_log ：自然语言驱动的日志检索**

功能定位：让运维/业务人员用日常语言查询日志，降低技术门槛

实现细节：

•MCP 对接：集成腾讯云CLS MCP，由MCP自动将自然语言转为查询语句，统一返回结构化日志结果

•调用逻辑：Agent 将用户问题（如 查询服务下线前 5 分钟的错误日志 ）直接转发给 CLS MCP，MCP 自动生成日志查询语句并返回结果，Agent 再将结果整理后提交给大模型。  

核心优势

•低门槛：让业务人员用日常语言查日志（如 服务下线前5分钟的错误日志 ），无需学Lucene/SQL语法

•动态适配：MCP 自动处理不同日志源的语法差异，统一输出格式。

典型场景举例：服务下线告警处理流程以 服务下线 告警为例，展示 Agent 如何协同 Tool 与 MCP 完成任务：  

1. 数据采集：调用query_prometheus_alerts获取告警详情（名称、触发时间）；
2. 时间校准：通过get_current_time计算告警持续时长（如 已持续11分钟 ）；
3. 日志回溯：调用query_log传入 广告微服务 下线前5分钟 错误日志 ，CLS MCP返回关键日志片段；
4. 知识补充：大模型触发query_internal_docs，检索 服务下线 处理步骤 文档，获取标准化操作指南；
5. 决策输出：整合上述数据，生成含日志摘要、处理步骤、历史案例的故障报告。

#### 总结

通过标准化Tool接口（实时告警数据、知识检索、时间感知）与灵活MCP集成（自然语言查询日志），让大模型从 被动对话 升级为 主动诊断 ，高效衔接监控数据、内部知识与业务系统，真正实现AI在运维场景的落地价值
