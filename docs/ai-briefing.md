# 專案說明：LearnLanguage-local（給其他 AI 的討論材料）

> **我想請你做的事**
> 這是我正在開發的個人語言學習 App。下面是目前已經敲定的架構、設計決策與進度。請你：
> 1. 建議**還應該新增哪些功能**，依「對學習效果的幫助 ÷ 實作成本」排序，並說明理由。
> 2. 指出目前設計中**可能的風險或盲點**。
> 3. 所有建議都必須符合第 2 節的硬體與架構限制；如果某個建議需要打破限制，請明確標註。
>
> 已經「決定並說明過理由」的項目（第 5 節），除非你有很強的反對理由，否則請以它們為前提。

---

## 1. 專案目標

- 個人用（只有我一個使用者）、本地優先的**網狀單字學習 + 閱讀刷題** App。
- 第一語言：英文（以多益 TOEIC 閱讀為目標）。第二語言：日文（JLPT），目前只預留介面、尚未實作。
- 學習理念：**不死記硬背**。每個單字是一個節點，帶有固定的關係邊，在閱讀與題目中反覆遇到。
- 解析與介面語言：繁體中文（台灣用語）。

## 2. 環境與硬性限制

| 項目 | 內容 |
|---|---|
| 主機 | Mac mini M4，16 GB 統一記憶體 |
| 本地模型 | Ollama，`qwen2.5:7b`（instruct 版），只綁 `127.0.0.1:11434` |
| 記憶體實測 | 7B Q4 權重 4.4 GB，載入約 5–5.5 GB |
| 同一台機器的其他用途 | 我平常在這台 Mac 開發 Android / Kotlin Multiplatform App：模擬器約 8 GB、Android Studio/Gradle 約 4.4 GB。**白天開發時幾乎沒有餘裕再載入模型** |
| 推論速度 | 7B 約 20–28 token/秒，一組題包需 40–60 秒 |
| 手機 | Android 與 iOS 都要能用。第一階段 PWA，之後用 KMP 包成 App |
| 網路 | Tailscale 私網，不對公網暴露 |
| 使用者技能 | 熟悉 Kotlin Multiplatform；後端用 Python |

## 3. 核心學習邏輯

### 3.1 網狀詞條
每個單字節點有 4 種固定關係邊：

| 邊 | 意義 | 例子 |
|---|---|---|
| family | 構詞與詞形變化 | decide → decision, decisive, decided |
| nuance | 語氣強弱、正式度的微差（日文可放敬語層級） | postpone vs delay vs put off |
| contrast | 反義或邏輯張力 | approve ↔ reject |
| collocation | 高頻動詞／介係詞搭配 | submit an invoice, comply with |

### 3.2 狀態追蹤
- 每個節點記錄 `learning / mastered`、`fail_count`、`streak`、`last_seen`；每條邊也有自己的 `fail_count`。
- 答錯 → fail_count+1、streak 歸零、回到 learning、對應的邊 fail_count+1。
- 連續答對 3 次且跨 2 天以上 → mastered。
- fail_count > 2 → 讓模型換一個**新場景**重寫例句。

### 3.3 閱讀題包（模仿多益）
每組題包：
- 1 篇 120–170 字職場短文（email / notice / chat），融入 1 個新核心詞與最多 3 個高 fail_count 舊詞。
- 3 題選擇題：

| 通用題型 | 多益對應 | 測什麼 | 錯誤選項允許的 error_type |
|---|---|---|---|
| form_cloze | Part 5 | 詞形、搭配 | form, collocation |
| context_cloze | Part 6 | 語氣、邏輯 | nuance, contrast |
| comprehension | Part 7 | 換句話說的理解 | unsupported |

- 每個選項附 error_type 與繁中淘汰理由，每題另有詳細解析 `explanation_zh`。
- 答錯時，依 error_type 回寫到對應的詞與邊。

### 3.4 閱讀反哺詞網
手機閱讀時點選不熟的字 → 存入待查佇列 → 同步回 Mac → 夜間由字典 + 模型補成網狀節點。

### 3.5 語境
跨部門技術溝通、外部廠商往來信件、日常旅遊攝影紀錄。

## 4. 系統架構

```
┌─────────── 手機（iOS / Android）───────────┐
│  PWA（之後 KMP App）                          │
│  · IndexedDB：離線題包、字卡、作答紀錄、待查單字 │
│  · 沒網路也能刷題                              │
└──────────────┬──────────────────────────────┘
               │ 有網路時批次同步（client_uuid 冪等）
               │ Tailscale 私網 + HTTPS（tailscale serve）
┌──────────────▼──────── Mac mini M4 ─────────┐
│  FastAPI（Bearer Token，只綁 127.0.0.1）       │
│        ↕                                      │
│  SQLite 主資料庫 ＋ 唯讀字典 dict_en.sqlite     │
│        ↑                                      │
│  夜間批次（launchd 02:00，caffeinate 防睡眠）    │
│        ↓                                      │
│  Ollama qwen2.5:7b（只在批次期間載入）          │
└──────────────────────────────────────────────┘
```

重點：
- **手機只跟 FastAPI 溝通**，Ollama 永不對外。
- **所有生成都在夜間批次**，跑完以 `keep_alive: 0` 釋放記憶體，白天模型佔用為 0。
- **離線優先**：手機一天同步一次即可。
- PWA 的 Service Worker 需要 HTTPS，因此用 `tailscale serve` 提供憑證。

## 5. 已決定的設計與理由

| 決策 | 理由 |
|---|---|
| 用 `qwen2.5:7b` instruct，不用 coder 版 | coder 版英文散文與繁中解析較弱，多語言能力也較差 |
| 不用 14B | 約 10–11 GB，和開發工具同時存在會嚴重 swap |
| 生成只在夜間批次，不做即時生成 | 7B 一組題包 40–60 秒；且白天要把記憶體留給開發 |
| **單字解釋用真正的字典，不讓模型寫** | 7B 約兩成解釋會「看起來對但其實錯」，字卡錯了很難發現 |
| 字典用 ECDICT（MIT，77 萬詞條） | 有音標、中英釋義、詞形變化、柯林斯星級、詞頻；簡體中文用 OpenCC `s2twp` 轉台灣用語 |
| 字典提供事實、模型只做延伸，App 上以 📖 / 🤖 標示來源 | 讓使用者知道哪些可全信、哪些是參考 |
| 模型的繁中輸出一律經 OpenCC 後處理 | Qwen 很容易輸出簡體 |
| 生成類 temperature 0.6–0.7 + seed，驗證類 temperature 0 | 全程 temperature 0 會讓「換場景重寫」產出同樣的句子 |
| Ollama Structured Outputs（format = JSON Schema），schema 不超過 2 層 | 7B 對深層巢狀不穩，也省記憶體 |
| 每次請求設 `num_ctx: 8192` | Ollama 預設 context 太小，超過會被無聲截斷 |
| 用通用題型 + 語言設定檔（profile） | 讓日文等其他語言能沿用同一套框架 |
| 維持題目庫存上限，而非固定每日題量 | 題目要反映最新弱點；舊題會過時 |

### 5.1 避免「雙正解」的設計（7B 出題最大風險）

1. **結構上**：選項攤平成 `a_text, a_error_type, a_reason_zh, … d_…`，加一個 `answer: "A"|"B"|"C"|"D"`。`is_correct` 不由模型產生，而是由 answer 推導，所以不可能有兩個正解。另外檢查「正解的 error_type 必須是 none、其餘都不是 none」，矛盾就重試。
2. **選項不交給模型**：測詞形時，四個選項直接取自字典的詞形變化（decide / decision / decisive / decisively），模型只寫挖空句子。
3. **限縮題型**：context_cloze 先以 contrast（邏輯轉折詞）為主；nuance 題必須有明確語境線索。
4. **Python 規則檢查**：選項不重複、空格標記恰好一次、Part 7 正解不可照抄原文、長度範圍、目標詞確實出現。
5. **盲解驗證**：另外呼叫一次模型、不給答案讓它作答，並逐一判斷每個選項是否合適；答案不一致或超過一個合適就退件。同時檢查解析是否支持答案。
6. 解析失敗或檢查不過，合計最多重試 1 次；再失敗就標記 rejected。

### 5.2 夜間批次流程

```
1. 統整：處理待查佇列 → 查字典 → 模型補網狀邊
2. 分析：當天作答 → 找出弱點詞與弱點邊類型
3. 規劃（Python，不交給模型）：每題分配唯一的（詞, 邊, 題型, 場景）組合
4. 生成（短文 → 出題）→ 5. 盲解驗證 → 6. 重做退件
7. 寫入當日報告（產出數、退件率、耗時）
```

- 不重複：規劃層組合不重複 + 題目 fingerprint 雜湊 + 與近 14 天題目做 n-gram 重疊比對。
- 開跑前檢查記憶體壓力，不足時延後或減量。
- 估算：10 篇短文 + 約 50 題（含詳細解析與驗證）約 45 分鐘到 1 小時，一晚綽綽有餘。題量只是想法，不是目標。

## 6. 資料模型（MVP）

```
words(id, lang, lemma, pos, phonetic, def_zh, def_en, sense_idx, def_source,
      attrs_json, example, example_scene,
      status[learning|mastered], fail_count, streak, last_seen, enriched, updated_at)
      UNIQUE(lang, lemma)
edges(id, word_id, type[family|nuance|contrast|collocation], target, target_pos,
      note_zh, source[dict|wordnet|llm], fail_count)
packs(id, profile, core_word_id, review_word_ids, genre, scene, passage,
      status[ready|served|rejected], model, created_at)
questions(id, pack_id, qtype, stem, options_json, answer, explanation_zh,
          target_word_id, target_edge_id, fingerprint, flagged)
attempts(id, client_uuid UNIQUE, question_id, chosen, is_correct, error_type, answered_at)
lookups(id, client_uuid UNIQUE, lang, raw_word, context_sentence, pack_id,
        status[pending|done|failed], created_at)
batch_runs(id, started_at, finished_at, produced, rejected, notes)
```

`attrs_json` 放各語言專屬資訊（例如日文讀音、JLPT 等級）。`flagged` 是 App 上「解析有誤」按鈕的回報。

## 7. API 端點（MVP）

| 端點 | 用途 |
|---|---|
| `GET /health` | Token、SQLite、Ollama 狀態與可用題包數 |
| `GET /packs?profile=&limit=` | 下載題包供離線快取 |
| `POST /sync` | 批次上傳作答與查詞（client_uuid 冪等） |
| `GET /words?lang=&since=` | 增量下載詞網（節點 + 邊） |
| `POST /jobs/packs` | 手動觸發批次生成 |

## 8. 多語言：語言設定檔（profile）

每個語言／考試一份 `profiles/<id>.yaml`，內容包括：語言、解析語言、使用的模型、長度單位（英文算字數、日文算字元）與範圍、文體、場景清單、通用題型對應到該考試的名稱、詞形比對器。

日文規劃（尚未實作）：
- 字典：JMdict（日英，CC BY-SA）；中文解釋沒有好的開源來源，可能需模型翻譯並標 🤖。
- 斷詞：後端 `sudachipy`，手機點字查詢用瀏覽器內建 `Intl.Segmenter('ja')`。
- 題型對應：文法 / 語彙・文脈 / 読解。nuance 邊用來表示敬語、丁寧語、常體的差異。

## 9. 目前進度

**已完成**（分支 `feat/scaffold-ecdict`）：
- 專案骨架：Python 3.12 + uv，`.gitignore` 排除 `.env`、SQLite 與下載資料。
- 設計文件 `docs/design.md`。
- ECDICT 匯入腳本：77 萬詞條，6 秒匯入，113 MB；中文轉台灣繁體；網路來源的釋義另存一欄並標「僅供參考」；建立「詞形 → 原形」對照表。
- 字典查詢模組，實測 decided → decide、went → go、analyses → analysis 等詞形還原正確。

**目前目錄結構**：
```
LearnLanguage/
├── docs/design.md
├── server/
│   ├── pyproject.toml
│   ├── scripts/import_ecdict.py
│   ├── src/learnlang/dictionary.py
│   └── data/            （不進 git：ecdict.csv、dict_en.sqlite）
└── README.md
```

**下一步**：建立主資料庫資料表 → Ollama client + Pydantic schema → 模型補網狀邊 → 出題流程 → FastAPI → PWA。

## 10. 已知問題與尚未決定的事

- ECDICT 沒有多益標記，需要另外匯入多益詞表（或先用牛津 3000 + 詞頻代替）。初期需要 500–1000 字的種子詞表。
- ECDICT 音標是舊式寫法（例如 `/'invɒis/`），不是標準 IPA。
- `better` 會還原成 `good`；高頻比較級、過去分詞形容詞（decided = 確定的）該以哪個詞條為主，尚未決定。
- 7B 寫的繁中解析可能出錯；目前只有盲解驗證和「解析有誤」按鈕兩道防線。
- collocation 邊目前只能靠模型生成，沒有可靠的開源搭配詞資料來驗證。
- 複習排程目前只有簡單規則（連對 3 次跨 2 天），還沒用 SM-2、FSRS 這類間隔重複演算法。

## 11. 請特別針對這些方向給建議（不限於此）

1. **複習排程**：要不要引入 FSRS 之類的演算法？在「網狀詞條 + 邊各自有 fail_count」的結構下該怎麼設計？
2. **聽力與發音**：多益有聽力；在本地、離線、記憶體有限的前提下，可行的 TTS / 發音方案？
3. **學習回饋**：該提供哪些統計或視覺化（例如弱點邊類型分布、詞網圖）才真的有用？
4. **詞網的使用方式**：除了出題，網狀關係還能怎麼用在學習上？
5. **題目品質**：還有什麼低成本的方法能提升 7B 出題的正確率？
6. **日文擴充**：目前的抽象（通用題型、profile、attrs_json）有沒有漏掉日文需要的東西？
7. **MVP 範圍**：有沒有哪些功能應該砍掉或延後？
