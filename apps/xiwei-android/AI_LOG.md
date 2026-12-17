# AI 辅助编程留痕（计划书 v6 3.2）

每个借助编码大模型生成的模块记四项：需求编号、核心提示词、人工核验结论、真实测试输出。
本轮代码全部由 Claude（Anthropic 的编码助手）在云端生成，团队成员还没有逐行审阅，所以「人工核验」一栏现在都是**待核验**，审完再改成结论和审阅人角色（匿名，写角色 A–D）。

## 需求来源

- 需求单：析微计划书 v6（2026-12-03），初赛 P0 闭环 A。
- 核心提示词（团队原话）：「看一下这版怎么样，可以的话直接开始写」，附 v6 计划书。
- 约束（团队定下的规则）：新代码放新目录和新分支，不删已有代码，不合并 master；代码简洁、不堆冗余；不用大创模型；模型密钥只放环境设置；技术选型由 AI 自定。

## 模块清单

| 需求编号 | 模块 | 位置 | AI 做了什么 | 测试 | 人工核验 |
| --- | --- | --- | --- | --- | --- |
| P0-1 | 读题结构化 | `packages/xiwei/xiwei/llm.py` | 严格 JSON Schema 请求体、回包自检、失败回落规则读题 | `tests/test_llm_server.py`（假回包，没连真模型） | 待核验 |
| P0-2 | 承重墙判定（v14 后只在训练模式里用） | `xiwei/engine.py`、`xiwei/api.py` | 只在学生点的前提上出题，四重门控都不过就判「不是承重墙」 | `tests/test_wall.py` | 待核验 |
| P0-3 | AI 帮助隔离 | `xiwei/api.py` | 看过提示的作答不更新 BKT 掌握度 | `tests/test_llm_server.py` | 待核验 |
| P0-4 | FastAPI 后端 | `xiwei/server.py` | `/parse`、`/call/{name}`，密钥只从环境变量读 | `tests/test_llm_server.py` | 待核验 |
| P0-5 | 冻结题集与评测 | `packages/xiwei/sets/frozen-46.jsonl`、`eval.py` | 46 道自编题和手算答案；拒发率、P95 统计 | `python eval.py` | 待核验（答案需人工复算） |
| P0-6 | FSRS-6 | `apps/xiwei-android/core/.../Fsrs.kt` | 按 py-fsrs 6.3.4 移植，金标逐步比对 | `FsrsTest`（金标由 `tools/fsrs_golden.py` 生成） | 待核验 |
| P0-7 | 击晕/封印判据 | `core/.../Seal.kt` | 隔天两次独立答对且 P(L) ≥ 0.95 才封印，辅助事件不动状态 | `SealTest` | 待核验 |
| P0-8 | 跨学科脆弱前提雷达 | `core/.../Radar.kt` | 六轴、三个元认知标签、同标签两轴偏弱合并预警 | `RadarTest` | 待核验 |
| P0-9 | 安卓 App | `apps/xiwei-android/app` | Compose 六页、分享入口、Room 账本、WorkManager 提醒、Chaquopy 内置引擎 | ktlint；模拟器冒烟测试 `EngineOnDeviceTest` | 待核验，未上真机 |

### v14 重写（2026-12-06）

- 需求单：析微项目计划书 v14 与改动清单（2026-12-06）。
- 核心提示词（团队原话）：「软件重写，还有 UI」。
- 约束同上，另加：界面着重手机端、Apple 液态玻璃风格。

| 需求编号 | 模块 | 位置 | AI 做了什么 | 测试 | 人工核验 |
| --- | --- | --- | --- | --- | --- |
| V14-1 | 门控 ③′ 双轴 | `xiwei/method.py`、`xiwei/engine.py` | 原方法写成求解器可查的适用前提；结果轴 × 方法轴定角色（不同 / 同答异理 / 不变量），任一轴判不了不出题 | `tests/test_engine.py`；`eval.py` 旧规则重放 | 待核验 |
| V14-2 | 规则与反例修复 | `xiwei/rule.py`、`xiwei/llm.py` | 规则四元组、有界族最短反例（SymPy 复核）、方向检查、旧反例回归、空条件检查；大模型只整理学生原话 | `tests/test_rule.py` | 待核验 |
| V14-3 | 先预测后揭示与三级提示 | `xiwei/api.py`、App 预测卡 | 预测「变不变」和失效步骤；跳过不判错；提示级数、带参照记入审计，不抬掌握度 | `tests/test_engine.py`；模拟器 `EngineOnDeviceTest` | 待核验 |
| V14-4 | 卡住问题 | `xiwei/solve.py` | 后台线程限时（异步异常），开不了线程的环境不限时 | `test_deadline_works_off_the_main_thread` | 待核验 |
| V14-5 | 手机界面重做 | `apps/xiwei-android/app/.../ui`、`SessionViewModel.kt`、`ledger/Ledger.kt` | 入口 / 预测 / 证据 / 记录四张卡、规则页、液态玻璃材质；账本 v1 → v2 迁移；分层证据代替百分比 | ktlint；CI 编译；模拟器测试 | 待核验，未上真机 |

### 完整 v14（2026-12-06）

- 需求单：析微项目计划书 v14 全部功能（含零世界）。
- 核心提示词（团队原话）：「完整计划书，幽灵世界这些吗」（语音输入，「幽灵世界」指零世界）、「全部做完再交给我」。
- 约束同上。

| 需求编号 | 模块 | 位置 | AI 做了什么 | 测试 | 人工核验 |
| --- | --- | --- | --- | --- | --- |
| V14-6 | 平行零世界 | `xiwei/null.py`、App `ui/Zero.kt` | 组间置换、样本级 / 按组切分、折内 / 切分前挑特征、双判据、缺组号拒跑；光谱图和审计徽章分享；桌面命令行 | `tests/test_null.py`；模拟器 `zeroWorldOnDevice` | 待核验 |
| V14-7 | 程序线（Python 循环边界） | `xiwei/code.py` 及 problem / operators / solve / render / method / diagnose / read | 从 AI 回答里取循环代码、挖起点 / 终点 / 比较符为前提槽，受限沙箱运行求答案，算子 O6 | `tests/test_code.py`；`sets/code-10.jsonl`；模拟器 `codeLineOnDevice` | 待核验 |
| V14-8 | 截图读题与纠偏 | `xiwei/ocr.py`、App `Photo.kt` | ML Kit 中文离线识别；OCR 常见错字按规则纠偏并逐条列出；读不出交回草稿手改 | `tests/test_ocr.py`；`sets/ocr-synthetic-31.jsonl`；模拟器 `PhotoOnDeviceTest` | 待核验，未用真实截图 |
| V14-9 | 条件依赖图敏感度排序 | `xiwei/engine.py` `sensitivity` | 每个前提的改动过门控，按「结论变或方法失效」比例排序，留一个干扰项；训练模式只亮这些 | `tests/test_engine.py` | 待核验 |
| V14-10 | 两阶段预计算 | App `SessionViewModel.kt` | 读题核对期间后台先出第一道变式，点「现在核验」直接用 | CI 编译；模拟器测试 | 待核验 |
| V14-11 | 留出集测试 | `packages/xiwei/sets/heldout-public*.jsonl`、`HELDOUT_REPORT.md`、`xiwei/read.py` / `problem.py` / `solve.py` / `engine.py`，App `androidTest/Sets.kt` | 从公开教材找 275 道新题分四批，每批先冻结再跑；按暴露的问题修读题和求解（希腊字母、任意函数名、实立方根、e^7 上限、πx、积分奇点判发散、端点没定义拒答），下一批新题复测；模拟器跑四批引擎和截图 | `tests/test_engine.py` 新增 9 条；`eval.py`；模拟器 `heldOutSetRunsOnDevice`、`screenshotsOfHeldOutSet` | 待核验（题面由 AI 抄写、大部分答案由 AI 用 SymPy 推导） |
| V14-12 | 截图读题修复 | `packages/xiwei/xiwei/ocr.py` / `api.py` / `problem.py`、`sets/heldout-public-5.jsonl`、`sets/heldout-code-6.jsonl`、`bench/screenshots.py`、`bench/ocr/`，App `Photo.kt` / `Reader.kt` / `OcrDumpTest.kt` / `PhotoOnDeviceTest.kt` | 先冻结两批新题（79 道数学、20 段代码），再照 275 道旧题的截图补纠偏规则、加「需核对」标记，App 改成每张认两遍比对；去掉没用的逐字置信度；识别乱码让解析器崩溃改成按读不出处理；代码截图照 code-10 补大小写、带点的 i、t= 当 +=、缩进 | `tests/test_engine.py` 新增误认、修补、代码修补测试（共 128 条）；`bench/screenshots.py` 五类统计；模拟器 `PhotoOnDeviceTest` | 待核验（规则和统计由 AI 写，第 5 批新题悄悄读错 3.4%，只在模拟器上测过） |

### 工程打磨（2026-12-07）

- 需求单：团队要求提速、精简、找边界漏洞、复盘技术方案。
- 核心提示词（团队原话）：「把代码性能提升100倍、删掉一半代码但保留所有功能、找出潜在边界条件和逻辑漏洞、假设有无限时间重新审视技术方案、以顶级工程师标准重新打磨项目」。
- 约束同上，另加：先量后改，每一步后各测试集结果不得退步。

| 需求编号 | 模块 | 位置 | AI 做了什么 | 测试 | 人工核验 |
| --- | --- | --- | --- | --- | --- |
| V14-13 | 提速与边界 | `xiwei/solve.py`（memo、限时）、`problem.py`（大数拦截）、`code.py`（沙箱算量上限）、`grade.py` / `method.py` / `engine.py` / `operators.py`（缓存、数值初筛）、`server.py`（排队）、`api.py`；App `Photo.kt`（大图缩小）；`bench/session.py` | 按题目指纹缓存求解和复核结果；慢的化简前先数值初筛；Math-Verify 延迟导入；超大数、超长循环在算之前拦下；限时可以嵌套；服务端一次算一道；判分对不上的变式给人话 | `tests/` 新增 12 条（共 140 条）；`eval.py` 8 个集逐题对比；`bench/session.py` 改前改后计时；模拟器复测；报告 `packages/xiwei/POLISH_REPORT.md` | 待核验（电脑上整轮 3–6 倍、判分约 200 倍，没到 100 倍；只在电脑和模拟器上测过） |

### 上午补修（2026-12-07）

- 需求单：团队要求把昨晚打磨报告里「修不了或暂不修」的 5 条修好，修完整套回归不退步；截图读题的改进要用没见过的新截图验证。
- 核心提示词（团队原话）：「先把昨晚改的修好」。
- 约束同上，另加：不能拿调过规则的截图算成绩。

| 需求编号 | 模块 | 位置 | AI 做了什么 | 测试 | 人工核验 |
| --- | --- | --- | --- | --- | --- |
| V14-14 | 卡死兜底、网页限时、缓存、截图比对、大模型回包 | `xiwei/worker.py`（新）、`server.py`、`solve.py`（Pyodide 限时、超时只记 60 秒、原函数代上下限、实根）、`read.py`、`ocr.py`、`api.py`、`problem.py`、`bench/screenshots.py`、`sets/heldout-public-7.jsonl`、`bench/ocr/heldout-7.jsonl`；App `EngineService.kt`（新）、`Engine.kt`、`Reader.kt`、`SessionViewModel.kt`、`AndroidManifest.xml` | 服务端求解放进子进程、卡住就结束重起；手机端引擎挪到独立进程，超时结束进程、下一次自动重起；网页版用 sys.monitoring 限时；超时缓存 60 秒过期；截图两遍比对忽略括号逗号、加结构检查；大模型回包解析和错误原因说人话；新收 88 道公开题（第 7 批），修掉它暴露的 4 个引擎问题 | `tests/` 共 154 条；`test_worker.py`；模拟器 `EngineOnDeviceTest`（卡住 3.1 秒后换进程接着算）、`LlmReplyTest`；8 个集逐题回归；第 7 批 264 张没见过的截图五类统计；零世界 26 条 | 待核验（只在电脑、模拟器和云端测过；第 7 批截图改前改后悄悄读错都是 0，改进在新图上证明不了） |

### 按 UI 设计规范重写界面（2026-12-11）

- 需求单：按团队给的 UI 设计提示词和计划书，把析微安卓端完整写出来：纸面学术风、无卡片框、六个界面和三个边界态，云端打包、模拟器逐屏截图。
- 核心提示词（团队原话）：「根据这个 UI 设计提示词以及那个计划书，把细微软件完完整整地写出来」。
- 约束：不和大创模型挂钩；不删用户内容（旧界面文件只从当前版本移走，git 历史里都在）；不合并主分支。

| 需求编号 | 模块 | 位置 | AI 做了什么 | 测试 | 人工核验 |
| --- | --- | --- | --- | --- | --- |
| V14-15 | 界面重写 | App `ui/Color.kt` / `Type.kt` / `Theme.kt` / `Components.kt`（设计系统），`ui/Home.kt` / `Check.kt` / `Verify.kt` / `Rule.kt` / `Zero.kt` / `SettingsScreen.kt`（新），`MainActivity.kt`、`SessionViewModel.kt`、`engine/Models.kt`、`Photo.kt`、`ledger/Ledger.kt`；`core/Radar.kt`（轴名）；引擎 `xiwei/ocr.py`（可疑字位置）、`api.py`（求解器版本、反例图、拒跑）、`null.py`（分组列名）；移走 `ui/Parts.kt`、`ui/Screens.kt`（旧玻璃界面） | 纸面配色与衬线/等宽字体、0.5dp 细线代替卡片；工作台极坐标雷达可点选筛队列；截图核对底部弹层（存疑字琥珀虚线、候选条）；步骤 1 前提芯片与干扰项脚注、步骤 2 三段判断与按需提示、揭晓页行内差异与求解器页脚；规则与反例（反例图、修补、回归）；零世界 KDE、回执三态、SHA-256 指纹、矢量徽章；低置信度、引擎拒出、按设计拒跑三个边界态；删除可撤销 | 引擎 `tests/` 共 158 条（电脑上）；ktlint；模拟器 `ScreenshotTest` 逐屏截图 | 待核验（只在模拟器和云端跑过，没上真机） |

### 全面找 bug、逐屏打磨（2026-12-12）

- 需求单：把软件再仔仔细细打磨一遍，找 bug、打磨 UI。
- 核心提示词（团队原话）：「那个软件再重新仔仔细细打磨一下，肯定会很多 bu还有 UI 仔仔细细打磨」。
- 约束同上。

| 需求编号 | 模块 | 位置 | AI 做了什么 | 测试 | 人工核验 |
| --- | --- | --- | --- | --- | --- |
| V14-16 | 打磨 | App `MainActivity.kt`、`SessionViewModel.kt`、`Settings.kt`、`engine/Reader.kt`、`ledger/Ledger.kt`、`ui/Verify.kt` / `Check.kt` / `Home.kt` / `Zero.kt` / `Components.kt` / `SettingsScreen.kt`；测试 `ScreenshotTest.kt` | 逐文件通读找 bug：转屏保留作答与输入；返回键回到来处、引擎在算时不退页；改题面时输入框不消失；雷达只在点到方向附近时筛选；按读出的题目结构去重；横屏正文限宽 600dp、雷达封顶 420dp、零世界 720dp 起两栏；键值块按字数对齐；接口地址清空回默认；零世界指纹只在数据变时重算；删掉没用的页脚组件 | ktlint；模拟器 `ScreenshotTest` 新增 `edges`（空输入、长题面、横屏、返回键、深色、1.3 倍字号），共 37 张截图；引擎 158 条（电脑上） | 待核验（只在模拟器和云端跑过，没上真机） |

### 大模型看图读题、界面重排（2026-12-13）

- 需求单：本地识别读题太差，改由大模型看图读题；界面太丑，整体重做。
- 核心提示词（团队原话）：「本地识别实在不行」「DeepSeek 应该可以吧」「UI 太丑了」。
- 约束同上；模型钥匙只放在手机设置或环境变量里，不写进代码，也不打进云端安装包（仓库是公开的）。

| 需求编号 | 模块 | 位置 | AI 做了什么 | 测试 | 人工核验 |
| --- | --- | --- | --- | --- | --- |
| V14-17 | 大模型看图读题 | 引擎 `xiwei/llm.py`（看图提示词、JSON 模式、关思考）、`api.py`（`see_request` / `see_result`）、`server.py`（默认 DeepSeek）；App `Photo.kt`（缩图转 JPEG）、`engine/Reader.kt`（`see`、`withImage`）、`SessionViewModel.kt`（先看图、失败回落本地）、`Settings.kt` / `SettingsScreen.kt`（默认 DeepSeek）、`engine/Engine.kt`（60 秒超时） | 截图先发给 DeepSeek 抄题面并出结构，本地 ML Kit 只兜底；没钥匙、出错都在提示条里说人话；图片不经过引擎进程 | 引擎 `tests/` 共 167 条（电脑上）；模拟器 `LlmReplyTest`、`ScreenshotTest` | 待核验（没用真钥匙调过，只用模拟回包测过） |
| V14-18 | 界面重排 | App `ui/Type.kt`、`Components.kt`（`math`、`Push`、`Stage`、`Steps`、`Figure`）、`Home.kt`、`Verify.kt`、`Check.kt`、`SettingsScreen.kt`、`Rule.kt`、`MainActivity.kt` | 公式改衬线数学排版；正文至少一屏高，主按钮推到页底；首页大号数字、常驻新建按钮；雷达未测方向按先验画空心点；步骤页顶上加步骤刻度；揭晓页答案两栏对照；抽屉随内容高；底栏透明 | ktlint；模拟器 `ScreenshotTest` 37 张截图逐张看过 | 待核验（只在模拟器和云端跑过，没上真机） |
| V14-19 | 录屏前查错 | App `SessionViewModel.kt`（退回本地后不再问第二遍大模型、读题中提示不提前消失）、`engine/Reader.kt`（`parse` 加 `ai`）、`engine/Engine.kt`（连接 15 秒、读超时可调）、`src/debug` 网络配置（测试版只放行 127.0.0.1 明文）；测试 `DeepSeekFlowTest.kt`（新）、`Dump.kt`（截图、通知权限共用）、`ScreenshotTest.kt` | 本机假 DeepSeek 模拟正常、慢、不回、格式不对、钥匙错、没余额、限流、服务器错、连不上、没填钥匙 | 模拟器 24 条（2 条按设计跳过）全过，云端运行 49270867534；ktlint | 待核验（没用真钥匙，没上真机） |
| V14-20 | AI 解答体检、你来改一处接入 App；看图请求 400 降级 | 引擎 `xiwei/steps.py`（新：等式链、逐步核对、改一处菜单和判定）、`read.py`（`solution` 从解答文字拆链）、`llm.py`（回包可带 `chain`，纯文字回包里取 JSON）、`api.py`（`checkup` / `edits` / `whatif`）；App `engine/Reader.kt`（400 时去掉 JSON 模式重发一次）、`engine/Models.kt`、`ledger/Ledger.kt`（预测单独记）、`SessionViewModel.kt`、`ui/Explore.kt`（新）、`ui/Verify.kt`、`MainActivity.kt`；测试 `tests/test_steps.py`（新）、`bench/steps_bench.py`（新）、`ExploreFlowTest.kt`（新）、`DeepSeekFlowTest.kt`、`ScreenshotTest.kt` | 24 份解答对照（12 正确、12 注入错误）、App 菜单 71 种改法；假 DeepSeek 对 JSON 模式回 400 | 电脑上 206 条单元测试、误报 0/12、定位 12/12；模拟器 29 条（2 条按设计跳过）全过，云端运行 49539766109；ktlint、ruff | 待核验（没用真钥匙，没上真机） |
| V14-21 | 临界变式、方法前提核查接入 App；体检依赖图排变式 | 引擎 `xiwei/critical.py`（扫描可限时，离原值近的先算）、`traps.py`（有界振荡不当 ∞/∞）、`api.py`（`critical` / `traps`；`generate` 收 `chain`、`aiBreaks`，回 `variant.ai`）、`engine.py`（AI 方法步骤失效记 W2）、`steps.py`（体检回 `breaks`；主部抵消措辞）；App `engine/Models.kt`、`SessionViewModel.kt`、`ui/Explore.kt`（`TrapsList`、临界候选、判后分段）、`ui/Verify.kt`；测试 `tests/test_hard.py`、`ExploreFlowTest.kt` | 对照 12-16 计划书列出 App 没做完的功能并补完：临界变式进「你来改一处」，方法前提核查接在体检后，体检的依赖图用来排变式和在揭示页说 AI 哪步不能照搬，矩阵秩算子补模拟器证据 | 电脑上引擎单元测试、ruff、critical/traps 两个基准；模拟器 ExploreFlowTest 新 3 条，截图 ex-07 到 ex-10 逐张看过 | 待核验（只在模拟器和云端跑过，没上真机） |

## 真实测试输出

见同目录 `TEST_REPORT.md`，数字都是 CI 和云端机器实际跑出来的，没有手填。
