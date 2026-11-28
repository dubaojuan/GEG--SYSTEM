# 鲜天麻智能分级系统（课程演示原型 · Java Web 版）

基于「基于智能识别与大模型解释的鲜天麻分级系统」课程论文实现的 **可运行演示原型**。
沿用论文中的五模块业务流程与分层架构，用 Java Web（Spring Boot）重写。

系统提供**两套可切换的分级引擎**（`application.properties` 中 `app.engine`）：

| 引擎 | 说明 | 是否需要显卡/权重 |
|---|---|---|
| `simulated`（默认备选） | 纯规则模拟，开箱即跑，不联网不装模型 | 不需要 |
| `real`（当前启用） | **GroundingDINO 开放词汇检测 + SAM 像素级分割**出掩码与缺陷，**Qwen2.5-VL-3B** 出解释 | 需要 CUDA 显卡 + 约 8.5GB 模型权重 |

> 说明：真实引擎用**别人在海量数据上预训练好的通用模型**，通过英文文字提示（如 `brown oval root`、
> `brown spot on root`）零标注地检出天麻主体与表面斑点——不针对天麻训练，因此对特定缺陷不会 100% 准。
> 旧的 U-Net 权重训练数据实为香蕉，已弃用。条文为教学演示节选，分级阈值为演示分档，**不可用于真实收购定价**。

### 本次升级功能
- **一张图多个天麻**：自动检测 1–n 个天麻，逐个分割、分级、估重、生成解释；多个时对话框内以表格汇总。
- **可选测量值 + 像素估重**：单重、最大长径改为可选；留空时按主体像素面积估算（界面标注 `*` 与"像素估算"）。
- **对话式判定结果**：右侧改为聊天式消息流，含参考等级、瑕疵占比、置信度、**原图 vs 分割叠加图**对比，可直接追问大模型；点图上编号可取消/恢复缺陷标注。
- **左侧目录拆分**：分级查询、历史查询两大模块。
- **真实大模型解释**：Qwen2.5-VL-3B 本地推理生成判定依据与问答（无权重时自动降级模板）。

---

## 一、快速启动（真实模型引擎，当前配置）

当前 `app.engine=real`，需先启动 Python 推理服务再启动 Java：

**第 0 步（仅首次）：准备模型环境**
```bash
# 使用已验证的 Conda 环境 tianma（Python3.10 + torch2.5+cu121，CUDA 可用）
# 安装依赖
install-python-deps.bat
# 下载 GroundingDINO + SAM 权重到 models/（走 hf-mirror，约 1GB）
python python_service/download_open_models.py
# 下载 Qwen2.5-VL-3B 权重到 models/qwen2.5-vl-3b/（走 hf-mirror，约 7.5GB）
python python_service/download_qwen.py
```

**第 1 步：启动 Python 推理服务**
```bash
start-python-service.bat        # 监听 http://127.0.0.1:8000
# 看到 "GroundingDINO + SAM 已加载" 即可
```

**第 2 步：启动 Java 服务**（方式见下方"一、快速启动"）
```bash
mvnw.cmd spring-boot:run
```
浏览器打开 <http://localhost:8080>。可通过 `GET /api/model/status` 确认引擎为 `real` 且 `active:true`。

> Qwen2.5-VL-3B 权重（约 7.5GB）已下载到 `models/qwen2.5-vl-3b/`，解释层与对话默认走真实大模型；
> 若删除权重则自动降级为**基于真实分割数据的结构化模板**，功能不受影响。

---

## 一、快速启动（模拟引擎备选）

若只想跑业务流程、不装任何模型，把 `application.properties` 改为 `app.engine=simulated` 后直接启动 Java 即可，
无需执行上面的 Python 步骤。

### 环境要求
- **JDK 17+**（已在 JDK 27 验证）
- 无需单独安装 Maven —— 项目自带 Maven Wrapper

### 启动方式

### 环境要求
- **JDK 17+**（已在 JDK 27 验证）
- 无需单独安装 Maven —— 项目自带 Maven Wrapper

### 启动方式

**先设置 JAVA_HOME**（本机 JDK 路径示例，若已配置可跳过）：

```bash
# Windows Git Bash / PowerShell
export JAVA_HOME="C:/Users/Administrator/.jdks/openjdk-27.0.1.0.3"   # 按你本机 JDK 路径调整
```

**方式 A：命令行（推荐）**

在项目根目录执行：

```bash
# Windows
mvnw.cmd spring-boot:run

# Linux / macOS
./mvnw spring-boot:run
```

**方式 B：IntelliJ IDEA**

1. File → Open，选择本目录（`GEG SYSTEM`）
2. 若首次打开提示 "Load Maven Projects"，点击确认；如编译报 `程序包 org.springframework.xxx 不存在`，执行 `File → Reload All` 或右键 `pom.xml → Maven → Reload Project`
3. 等待依赖下载完成（Maven 依赖由 `.idea/libraries/Maven_Dependencies.xml` 同步给 IDEA 编译器）
4. 在右上角运行配置下拉框选择 **GastrodiaApplication**（已内置于 `.idea/runConfigurations/`，含消除 SQLite 原生库警告的 JVM 参数），点击运行
   - 若用右键 `main` 方法生成的临时配置，可手动在 VM options 加上 `--enable-native-access=ALL-UNNAMED`
   - 确保 Project SDK 为 JDK 17+

### 访问
浏览器打开：<http://localhost:8080>

---

## 二、功能演示

系统界面分三区：

| 区域 | 功能 |
|---|---|
| **左侧 · 样品录入** | 上传一张样品照片，填写单重、长径、产地、采挖日期；前端拦截缺图与数值越界 |
| **中间 · 判定结果** | 参考等级、瑕疵占比 R、置信度、可放大的掩码叠加图、编号缺陷标注（可取消/恢复/新增）、逐条判定依据、引用条文原文、缺陷描述、处理建议、追问复核、采纳/人工改判 |
| **右侧 · 历史记录** | 按批次/日期/等级筛选，点击查看详情（回看全过程），导出 CSV |

**典型流程：**
1. 上传一张样品照片（任意 JPG/PNG 即可，模拟分割会按颜色提取主体轮廓并生成演示掩码）
2. 填入单重 42 克、长径 78 毫米
3. 点击「开始判定」→ 得到参考等级、瑕疵占比与掩码图，随后给出判定依据与条文引用
4. **查看/编辑标注**：点「🔍 点击放大」放大掩码图；缺陷以编号圆点标记（红褐=自动检测，蓝色=人工新增）。点击编号即可取消或恢复该标注，瑕疵占比与判定依据会自动重算
5. **新增标注**：点「➕ 新增标注」后，在图片上点击缺陷位置即可添加人工标注
6. **对话复核**：在追问框说「缺陷1检测错误，取消标注」即可联动取消对应标注，也可用中文数字（如「缺陷二取消」）
7. 如对结论有异议，可「人工改判」（填原因）或追问（如「为什么判二级？」）
8. 右侧按批次查询、导出报表

---

## 三、技术架构

沿用论文的分层结构（自顶向下）：

```
交互层   浏览器页面（单页三区布局，原生 HTML/CSS/JS）
   ↓
功能层   Spring Boot Controller + GradingService（一次判定从头串到尾）
   ↓
大模型增强层  ExplanationService + 条文知识库 + 检索 + 三个解释接口 + 统一模型适配
   ↓
算法层   VisionPipeline：预处理 → 分割 → 特征量化 → 分级（模拟实现，可插拔）
   ↓
数据层   SQLite（判定记录）+ uploads/（原图、掩码）+ knowledge/clauses.json（条文）
```

**五个业务模块 + 大模型增强层**（对应论文表 1）：

| 模块 | 实现位置 | 说明 |
|---|---|---|
| 图像导入与管理 | `GradingService` / `ImageStorage` | 照片上传、路径规范化 |
| 预处理与增强 | `pipeline/Preprocessor` | 尺寸归一、轻度去噪、清晰度检查（模糊拦截） |
| 分割与缺陷提取 | `pipeline/Segmentor` | 模拟 U-Net：生成可复现的缺陷掩码并叠加显示 |
| 特征量化 | `pipeline/FeatureQuantifier` | 瑕疵占比 R、颜色分布、参考等级 |
| 分级与报告 | `GradingService` / `ExportController` | 结果校验、入库、CSV 导出 |
| 大模型增强层 | `llm/` + `service/ExplanationService` | 依据生成、缺陷描述、问答复核、输出校验 |

**大模型适配接口可替换**：业务层只依赖 `llm/ModelAdapter` 接口。
要接入真实 Qwen2.5-VL，只需新增一个实现类替换 `SimulatedModelAdapter`（Bean 注入），
页面与数据库无需改动 —— 对应论文「把大模型当作可替换的解释能力」的设计。

---

## 四、数据设计

`grading_records` 表字段对应论文 3.4 节，围绕可追溯设计：
记录编号、批次号、样品图像路径、掩码路径、单重、长径、产地、采挖日期、
命中条文编号、参考等级、特征值、大模型依据与原始返回、最终等级、复核状态、
修改原因、问答记录、创建时间。照片与掩码以文件存放，数据库只存路径；
参考等级与最终等级分字段，便于分析两者差异。

`defects` 字段以 JSON 数组保存缺陷标注，每项含：编号、归一化中心坐标(cx,cy)、
半径(rx,ry)、来源(AUTO 自动检测 / MANUAL 人工新增)、是否启用(active)、原因说明。
人工取消/新增标注后会重绘叠加图并按保留缺陷面积重算瑕疵占比，标注变化全程可追溯。

---

## 五、目录结构

```
GEG SYSTEM/
├── pom.xml                       # Spring Boot 构建配置
├── mvnw / mvnw.cmd                # Maven Wrapper（无需单独装 Maven）
├── .mvn/wrapper/                 # Wrapper 依赖
├── src/main/
│   ├── java/com/geg/gastrodia/
│   │   ├── GastrodiaApplication.java   # 启动类
│   │   ├── config/                # 配置与 Web 映射
│   │   ├── model/                 # 实体与枚举
│   │   ├── dto/                   # 请求/响应对象
│   │   ├── repository/            # SQLite 数据访问
│   │   ├── pipeline/              # 视觉分级流水线（模拟）
│   │   ├── llm/                   # 大模型适配层（可插拔）
│   │   ├── service/               # 业务编排
│   │   ├── controller/            # REST API + 页面
│   │   └── util/                  # 工具
│   └── resources/
│       ├── application.properties
│       ├── knowledge/clauses.json # 条文知识库（16 条示例）
│       ├── templates/index.html   # 三区界面
│       └── static/                # CSS / JS
├── data/grading.db                # 运行后生成
├── uploads/                       # 运行后生成的照片与掩码
└── README.md
```

---

## 六、配置项

`src/main/resources/application.properties`：

| 配置 | 默认值 | 说明 |
|---|---|---|
| `server.port` | 8080 | 服务端口 |
| `app.upload-dir` | ./uploads | 图片与掩码目录 |
| `app.knowledge-file` | classpath:knowledge/clauses.json | 条文知识库 |
| `app.low-confidence-threshold` | 0.6 | 低置信转人工阈值（演示经验值） |

---

## 七、免责声明

- 视觉分割与多模态大模型为**模拟实现**，输出结果仅用于演示流程，不代表真实识别精度。
- 条文节选仅用于教学演示，正式使用须由业务部门核对标准版本与适用范围。
- 系统定位为**辅助工具**，非自动定价系统。
