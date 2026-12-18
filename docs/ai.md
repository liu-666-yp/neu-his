# T08 · 医生复核 AI 病历草稿

用两条虚构问诊演示检索增强生成（RAG）。本机语言模型根据检索到的问诊记录要点，将原句分配到主诉和现病史。医生可以改写或丢弃草稿。模型没有写库、确诊、执行处方或访问真实病历的工具。本演示只用于课程。

## 启动本机模型

下载适合系统的 [llama.cpp b13435](https://github.com/ggml-org/llama.cpp/releases/tag/b13435) 和 [Qwen2.5-0.5B-Instruct 的 Q4_K_M 文件](https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/blob/main/qwen2.5-0.5b-instruct-q4_k_m.gguf)。模型约 491 MB，存放在仓库外。也可从 [Qwen 官方 ModelScope 仓库](https://modelscope.cn/models/Qwen/Qwen2.5-0.5B-Instruct-GGUF/files) 取得同名文件。课程验证所用 GGUF 的 SHA256 为 `74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db`。

将模型路径改为本机实际路径，在含有 `llama-server` 的目录运行下列命令，保持终端开启。

```sh
./llama-server -m /path/to/qwen2.5-0.5b-instruct-q4_k_m.gguf \
  --host 127.0.0.1 --port 18089 --alias his-local -c 2048 -np 1 \
  --no-webui --no-slots --no-cache-prompt --log-disable
```

用 `curl -fsS http://127.0.0.1:18089/health` 验证服务就绪。后端只访问 127.0.0.1，不走代理或重定向。需要改端口时，同时更改命令中的端口和后端环境变量 `HIS_AI_PORT`。请求使用本地服务的聊天补全接口及 JSON Schema 约束解码。[llama.cpp 接口说明](https://github.com/ggml-org/llama.cpp/blob/master/tools/server/README.md#post-v1chatcompletions-openai-compatible-chat-completions-api)

## 演示路径

1. 按[启动说明](../README.md)运行应用，按[账号配置](../backend/README.md)启用医生登录。使用模拟门诊医生 `doctor1` 登录，选择自己接诊中的挂号。空库导入后可用挂号 1。界面由 T14 工作台接入，单独部署 T08 时可先验证接口及组件。
2. 在医生病历表单选择“运动后踝痛”，点“生成草稿”。核对问诊原文、依据 H02 和两个可编辑字段。原文第二句是主诉，第一句归入现病史。
3. 点“放弃草稿”，确认原表单不变。换“咳嗽问诊”，应命中 H01。编辑主诉后点“确认填入表单”，检查其余字段。正式写入仍需医生点击保存病历。
4. 关闭模型服务，再生成应显示手工录入提示。核对表单仍可编辑。切换挂号或登录后，上一份草稿和在途请求都会清除。模型超时、空响应和输出不符合原文时同样允许手工录入。

## 数据边界与验证

`POST /api/v1/ai/drafts` 只接受整数 `visitId` 和样例代号 `sampleId`。后端从已认证的医生身份出发，生成前后分别核对本次挂号是否归本人且处于 ACTIVE 状态。无权访问时返回 403。服务只将预先编写的模拟语句和相关记录要点交给模型。患者标识、角色、挂号 ID、令牌和在库病历均不进入模型输入。

对模拟语句做关键词匹配，取命中词数最高的一条自编问诊记录要点。H01 关注咳嗽时长、发作时段和痰，H02 关注部位、运动和行走感受，H03 关注头痛部位和发作频次。没有命中则停止生成。答案必须恰好包含两个字段，每个字段摘取不同的模拟原句。模型负责判断归类，归类仍可能出错，必须人工核对。教学样例不能扩展为真实患者资料输入。此版本未启用 MCP。

| 场景 | 服务端结果 | 验证方式 |
| --- | --- | --- |
| `doctor1`、挂号 1、`cough` | 200，H01，主诉为“咳嗽3天” | 本机 JAR、H2 和真实 Qwen 模型 |
| `doctor1`、挂号 1、`sprain` | 200，H02，主诉为“右踝疼痛1天” | 本机 JAR、H2 和真实 Qwen 模型 |
| 同一患者不同医生的挂号、未接诊、窗口或预览账号 | 403 | 本机实际登录并发送 HTTP 请求 |
| 空结果、字段多余、编造句子、慢响应 | 502 或 504，不写病历及处方 | 临时模型服务和自动化测试 |
| 取消、手工编辑、确认、切换挂号时旧请求晚到 | 仅确认时向病历表单传递两个字段 | Vue 组件测试 |

```sh
(cd backend && mvn -B -Dtest=DraftApiTest test)
(cd frontend && npm test -- tests/ai-draft.spec.ts)
```

Codex 辅助编写示例、实现及测试。模型权重不随代码分发。每次提交前按实际情况另记人工修改、验证与尚未联调的内容。
