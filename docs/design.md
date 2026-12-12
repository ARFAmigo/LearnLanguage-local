# LearnLanguage-local 設計紀錄

個人用、本地優先的網狀語言學習 App。第一語言英文（多益），第二語言日文（JLPT，只預留欄位、尚未實作）。

> 2026-12-12 更新：納入多份外部 AI 審閱的結論（見第 10 節），路線改為「人工題包＋離線流程先行，再接 Ollama」，手機端先做 Android 原生 App。

## 1. 架構

```
Android App（Kotlin；KMP 結構，iOS 之後再加）
  · 手機本地 SQLite：題包、字卡、複習項目、作答紀錄、待查單字
  · 打開 App 時同步；之後用 WorkManager 背景同步
        │  Tailscale 私網 + HTTPS（tailscale serve）
Mac mini M4（16 GB）
  · FastAPI（Bearer Token，只綁 127.0.0.1）←→ SQLite（app.sqlite）
  · 唯讀字典 dict_en.sqlite（ATTACH，mode=ro）
  · 夜間批次（launchd 02:00；pmset 01:58 先喚醒；caffeinate 防睡眠）
  · Ollama（只綁 127.0.0.1:11434，只在批次期間載入）
```

原則：
- **手機只跟 FastAPI 溝通**，Ollama 不對外。
- **生成全部在夜間批次**，白天 Ollama 佔用為 0（`keep_alive: 0`），不影響開發 App。
- **離線優先**：刷題、複習、查已快取的字都不需要連線；同步靠 `client_uuid` 冪等。
- 為什麼先做 Android 原生：iOS 原生 App 沒有付費開發者帳號時每 7 天要重簽；Android 可直接裝 APK。原生 App 的本地儲存、背景同步、提醒通知都比 PWA 穩定。Android 預設禁止明文 HTTP，所以仍走 `tailscale serve` 的 HTTPS。

## 2. 模型

- 出題／延伸：`qwen2.5:7b`（instruct）。不用 coder 版，也不用 14B（開發時記憶體放不下）。
- 實測：7B Q4 權重 4.4 GB，載入約 5–5.5 GB；開發時（模擬器約 8 GB + Android Studio 約 4.4 GB）同時載入會很緊 → 只在夜間跑；開跑前檢查記憶體壓力，不足就延後或減量。
- Ollama：`OLLAMA_MAX_LOADED_MODELS=1`、`OLLAMA_NUM_PARALLEL=1`、`OLLAMA_FLASH_ATTENTION=1`；每次請求帶 `num_ctx: 8192`。
- 繁中：Pydantic 驗證完成後，**只對中文欄位逐欄**套 OpenCC `s2twp`，不對整包 JSON 轉換。
- temperature：生成類 0.6–0.7 + seed + Python 指定未用過的場景；驗證類 0。

## 3. 字典與 AI 的分工

**字典提供事實，模型只做延伸。**

| 內容 | 來源 | App 標示 |
|---|---|---|
| 音標、中文釋義、英文釋義 | ECDICT（MIT） | 📖 |
| 詞形變化（decide → decided） | ECDICT `exchange` | 📖 |
| 衍生詞（decide → decision） | 模型提出 → 只能確認拼字存在，**關係本身未驗證** | 🤖 |
| nuance / contrast | WordNet 候選（先用 ECDICT 詞頻、柯林斯星級濾掉冷僻詞）+ 模型寫差異說明 | 🤖 |
| collocation、例句 | 模型 | 🤖（未經人工確認前不當唯一正解） |
| 人工撰寫或校對過的內容 | 人工 | ✍️ |
| 本句用的是哪個義項 | 模型只能從字典義項中選（schema 動態填入 enum） | 📖+🤖 |

- 中文為簡體 → 匯入時轉台灣用語；`[网络]` 釋義另存並標「僅供參考」。
- 表層形本身有獨立高頻釋義時（decided = 確定的、better），建成獨立節點，再用一條 📖 family 邊連回原形。
- 唯讀字典以 ATTACH 掛載；SQLite 無法跨資料庫強制外鍵，引用由 Python 檢查。

## 4. 學習模型：詞條、複習項目、作答

- `words`：查字入口與詞網節點（UNIQUE(lang, lemma)），存字典快照。
- `edges`：4 種關係邊（family / nuance / contrast / collocation），UNIQUE(word_id, type, target, target_pos)。
- **`review_items`：真正排程的單位**，是「某個義項」或「某條關係邊」。例如 `issue`（問題）與 `issue`（發布）各自獨立；`comply with` 有自己的進度。**只替實際學過或答錯過的項目建立。**
- 間隔：**1 → 3 → 7 → 14 天**，答錯隔天再出；連對 3 次且跨 2 天顯示「已熟悉」標記，但之後仍抽查。同一天內同一項目重複遇到只算一次。完整保留作答紀錄，資料夠了再考慮 FSRS。
- 「跨天」依手機的 `answered_at`（本地時區）計算，不用伺服器收到的時間。
- **只在題目明確測了某個項目時才更新它的進度**（每題最多一個 `target_item_id`）。閱讀理解題答錯記為閱讀錯誤，不回寫到詞或邊。選項的 `error_type` 只用於解析。
- 複習畫面：**先想再揭曉**（挖空句 → 自評「想到了／沒想起來」）；四選一只用在閱讀題包。
- 點字查詢：先顯示當初遇到的原句與搭配，再展開其他義項。

## 5. 出題設計

### 通用題型

| qtype | 多益 | JLPT（預留） | 允許的錯誤類型 |
|---|---|---|---|
| form_cloze | Part 5（獨立句，`____` 空格） | 文法 | form, collocation |
| context_cloze | Part 6（短文中的 `[[B1]]` 空格） | 語彙・文脈 | nuance, contrast |
| comprehension | Part 7（必附原文證據 `evidence`） | 読解 | unsupported |

### 題目格式

- 模型輸出：選項攤平成 `a_text, a_error_type, a_reason_zh … d_…` + `answer` + `explanation_zh` + `evidence`，維持 2 層內。
- 儲存：`options_json`（4 個 `{text, error_type, reason_zh}`）。
- `answer` 只消除「資料上有兩個正解」的矛盾，**不保證英文本身沒有雙解**；語意上的雙解靠下面的防線。

### 雙解防線

1. **首批只上架人工校對題**，當作檢查 7B 的基準。
2. **詞形題**：四個選項都必須在字典查得到（不依賴衍生關係是否正確）；檢查器列出各選項的 ECDICT 詞性，供人工或盲解確認只有一個合文法（reimburse / reimbursed 同為動詞，詞性不一定互斥）。
3. **閱讀題**：必附 `evidence`，程式確認是原文的子字串，盲解時判斷證據是否支持答案。
4. **限縮題型**：context_cloze 先以邏輯轉折為主；近義詞題等前兩類穩定再開。
5. **Python 規則檢查**（`learnlang.validate`，人工題與模型題共用）：選項不重複、正解 error_type 為 none 且其餘不是、錯誤類型符合題型、`[[B1]]` 恰好一次（先填回正解再檢查目標詞）、長度範圍、核心詞確實出現。
6. **盲解驗證**：temperature 0、不給答案；答案不一致或超過一個選項合適就退件。已知限制：同一個 7B 可能出題和驗證都漏掉同一種歧義，所以要用人工題量測實際錯誤率。
7. **選項洗牌**：驗證通過後由 Python 隨機排列，平均分配正解位置，並同步重新對應解析。

解析失敗或檢查不過，合計最多重試 1 次；再失敗標記 `rejected`。

### Part 5 單句填空（`server/src/learnlang/part5.py`）

- 每題存成一個 `genre = 'part5'`、沒有短文、只有一題的題包，所以派送、確認、評分、複習排程、去重都沿用題包的機制；`GET /packs?kind=part5|reading` 分開抓。
- 詞性題：選項是 ECDICT 的變化形。詞彙題：模型寫句子並提議 5 個看起來合理的錯誤選項，最多採用 1 個，其餘從字典挑同詞性、同級別附近、中文釋義不重疊的字，答案是過去式時錯誤選項也換成過去式。文法題：選項必須來自固定清單（介系詞／連接詞／關係代名詞／代名詞），時態題的四個選項必須都是同一個動詞的形式。
- 三種題型都要通過換順序盲解兩次。
- 上限另外計算（`settings` 的 `part5_cap:{profile}`，預設 300）。手機一次出 `part5Size` 題（5–30），交卷前答案只存在手機的草稿裡，交卷時才送出作答。

## 6. 夜間批次

```
1. 處理 job_requests 與待查佇列 → 查字典 → 模型補網狀邊
2. 分析當天作答 → 弱點項目
3. 規劃（Python）：每題分配唯一的（項目, 題型, 場景）；刻意把彼此有邊相連的詞放進同一篇
4. 全部生成（7B）→ 5. 統一驗證 → 6. 重做退件 → 7. 寫入 batch_runs
```

- 維持庫存上限（未作答約 3 天份），不固定每日題量。
- 不重複：規劃層組合 + fingerprint + 近 14 天 n-gram 重疊。
- 實際耗時預估 60–90 分鐘。

## 7. 資料表（`server/src/learnlang/db.py`）

```
words(id, lang, lemma, pos, phonetic, reading, senses_json, def_source, attrs_json, enriched, …)
edges(id, word_id, type, target, target_pos, note_zh, example, source[dict|wordnet|llm|manual])
review_items(id, word_id, kind[sense|edge], sense_idx, edge_id, cloze, answer, context_sentence,
             due_at, interval_days, reps, lapses, streak, familiar, last_seen)
packs(id, slug, profile, genre, scene, title, passage, tokens_json, source[manual|llm], model,
      status[ready|delivered|acked|retired|rejected], delivered_at, acked_at)
questions(id, pack_id, version, qtype, stem, options_json, answer, explanation_zh, evidence,
          target_item_id, fingerprint, status[active|flagged|retired], replaces_id)
attempts(id, client_uuid UNIQUE, kind[question|review], question_id, question_version,
         review_item_id, chosen, self_grade, is_correct, answered_at, received_at)
lookups(id, client_uuid UNIQUE, lang, raw_word, context_sentence, pack_id, word_id, status)
job_requests(id, kind, payload_json, status, requested_at)
batch_runs(id, started_at, finished_at, produced, rejected, notes)
```

- 已發出的題目不修改；修題 = 新增一筆（`replaces_id`）並下架舊題。手機作答時帶上 `question_version`。
- 題包：下載後標 `delivered` 但仍可重抓（手機用 ID 去重）；`/sync` 帶回 `acked_pack_ids` 才標 `acked`。
- 「新增作答」與「更新進度」在同一個 SQLite 交易內完成。
- 日文預留：`words.reading`、`packs.tokens_json`（後端 sudachipy 預先斷詞，含表層形與辞書形）。

## 8. API 端點

| 端點 | 用途 |
|---|---|
| `GET /health` | Token、SQLite、Ollama 狀態與可用題包數 |
| `GET /packs?profile=&limit=&restore=` | 下載題包（ready + 尚未 acked 的 delivered）；`restore=true` 供重裝或清除資料的手機使用，連已 acked 的題包與已上傳的作答一起還原 |
| `POST /sync` | 上傳作答、查詞、`acked_pack_ids`；回傳更新後的複習項目 |
| `GET /words?lang=&since=` | 增量下載詞網 |
| `POST /jobs/packs` | **只寫入 job_requests**，留給夜間批次，絕不直接喚起 Ollama |

## 9. 語言設定檔

`server/profiles/<id>.toml`（用標準函式庫 `tomllib`，不需額外套件）：語言、解析語言、模型、長度單位與範圍、文體、場景、qtype 對應。日文之後再加 `ja-jlpt.toml`。

## 10. 路線圖

1. ✅ 骨架 + ECDICT 匯入
2. **SQLite 資料表 + 3 組人工題包**（進行中）
3. FastAPI 端點 + 複習排程
4. Android App：今日複習、讀一篇、詞卡；實測「下載 → 飛航模式作答 → 重連同步」，重送同一筆只更新一次
5. 實際用一週
6. 夜間 Ollama 出題（詞形 + 閱讀兩類），用人工題量退件率與錯誤率
7. 依使用情況再決定：聽力音檔（Piper／macOS `say`）、造句批改、最小對比句卡、FSRS、日文、iOS

## 11. 版本控制

- `.env`（Token）、`*.sqlite`（個人學習紀錄）、下載的字典檔都不進 git。
