# LearnLanguage-local 設計紀錄

個人用、本地優先的網狀語言學習 App。第一語言英文（多益），第二語言日文（JLPT，介面先預留、尚未實作）。

## 1. 架構

```
手機（PWA → 之後 KMP App）
  · IndexedDB：離線題包、字卡、作答紀錄、待查單字
        │  有網路時批次同步
        │  Tailscale 私網 + HTTPS（tailscale serve）
Mac mini M4（16 GB）
  · FastAPI（Bearer Token，只綁 127.0.0.1）←→ SQLite
  · 夜間批次（launchd 02:00）
  · Ollama（只綁 127.0.0.1:11434）
```

原則：
- **手機只跟 FastAPI 溝通**，Ollama 不對外。
- **生成全部在夜間批次**，白天 Ollama 佔用為 0（`keep_alive: 0`），不影響開發 App。
- **離線優先**：同步是批次的，靠 `client_uuid` 冪等。
- PWA 的 Service Worker 需要 HTTPS → 一定要走 `tailscale serve`，不能用 `http://100.x.x.x`。

## 2. 模型

- 出題/延伸：`qwen2.5:7b`（instruct）。coder 版英文散文與繁中解析較弱，不採用。
- 實測記憶體：7B Q4 權重 4.4 GB，載入約 5–5.5 GB。開發時（模擬器約 8 GB + Android Studio 約 4.4 GB）同時載入會很緊 → 只在夜間跑。
- 14B 暫不採用（約 10–11 GB，開發時放不下）；未來若晚上關掉開發工具，可作為驗證模型。
- Ollama 設定：`OLLAMA_MAX_LOADED_MODELS=1`、`OLLAMA_NUM_PARALLEL=1`、`OLLAMA_FLASH_ATTENTION=1`；每次請求帶 `num_ctx: 8192`（預設值太小會被無聲截斷）。
- 繁中：模型輸出一律經 OpenCC `s2twp` 後處理。
- temperature：生成類 0.6–0.7 + 固定 seed + Python 指定未用過的場景；驗證類 0。

## 3. 字典與 AI 的分工

**字典提供事實，模型只做延伸。** 單字解釋不交給 7B 生成。

| 內容 | 來源 | App 標示 |
|---|---|---|
| 音標、中文釋義、英文釋義 | ECDICT（MIT） | 📖 |
| 詞形變化 | ECDICT `exchange` | 📖 |
| 衍生詞（decide → decision） | 模型提出，ECDICT 查得到才收 | 📖 驗證過 |
| nuance / contrast | WordNet 候選 + 模型寫中文差異說明 | 🤖 |
| collocation、例句 | 模型 | 🤖 |
| 本句用的是哪個義項 | 模型只能從字典義項中選（enum） | 📖+🤖 |

- ECDICT 中文為簡體 → 匯入時用 OpenCC `s2twp` 轉台灣用語。
- ECDICT 沒有多益標記 → 另外匯入多益詞表，或先用牛津 3000 + 詞頻代替。
- 字典獨立存成唯讀 `dict_en.sqlite`，以 `ATTACH` 掛進主資料庫。日文之後用 JMdict（日英，CC BY-SA），中文解釋需模型翻譯並標 🤖。

## 4. 出題設計

### 通用題型（不綁語言）

| qtype | 多益 | JLPT（預留） | 允許的 error_type |
|---|---|---|---|
| form_cloze | Part 5 | 文法 | form, collocation |
| context_cloze | Part 6 | 語彙・文脈 | nuance, contrast |
| comprehension | Part 7 | 読解 | unsupported |

error_type：`none / form / collocation / nuance / contrast / unsupported`（原 `family_pos` 改名為 `form`，以涵蓋日文活用）。

### Schema 攤平在 2 層內

```
root.questions[] = { qtype, stem,
  a_text, a_error_type, a_reason_zh, … d_…,
  answer: "A"|"B"|"C"|"D", explanation_zh }
```

- `is_correct` 不由模型產生，由 `answer` 推導 → 結構上不可能雙正解。
- 互相核對：正解的 error_type 必須是 `none`，其餘三個都不能是 `none`。

### 雙解防線

1. **選項不交給模型**：form_cloze 測詞形時，選項直接取自字典的 family。
2. **限縮題型**：context_cloze 先以 contrast（邏輯轉折）為主；nuance 題必須有明確語境線索。
3. **Python 規則檢查**：選項不重複、空格標記 `[[B1]]` 恰好一次、Part 7 正解不得照抄原文、長度範圍（英文算字數、日文算字元）、目標詞以詞形比對確實出現。
4. **盲解驗證**：temperature 0、不給答案，讓模型作答並判斷每個選項 fits / not_fits；答案不一致或超過一個 fits 就退件。同時檢查 explanation_zh 是否支持答案。

解析失敗或語意檢查不過，合計最多重試 1 次；再失敗標記 `rejected`。

### 生成流程（每組題包 3 段呼叫）

1. 短文（120–170 字，email / notice / chat）
2. 出題（攤平 schema）
3. 盲解驗證

## 5. 夜間批次

```
1. 統整：處理待查佇列 → 字典查詢 → 模型補網狀邊
2. 分析：當天作答 → 弱點詞與弱點邊類型
3. 規劃（Python）：每題分配唯一的（詞, 邊, 題型, 場景）
4. 生成 → 5. 驗證 → 6. 重做退件
7. 寫入 batch_runs 報告
```

- **維持庫存上限**而非固定每日題量（未作答不超過約 3 天份），讓題目反映最新弱點。
- 不重複：規劃層組合不重複 + fingerprint 雜湊 + 與近 14 天題目的 n-gram 重疊檢查。
- 開跑前檢查記憶體壓力，不足時延後或減量。
- 執行期間用 `caffeinate` 防止睡眠。
- 初期需匯入種子詞表（500–1000 字），題目才有足夠材料。

## 6. 語言設定檔（profile）

每個語言/考試一份 `profiles/<id>.yaml`：語言、解析語言（zh-TW）、模型、長度單位與範圍、文體、場景清單、qtype 對應、詞形比對器（英文 `en_simple`；日文之後用 `sudachipy`）。手機點字查詢：英文靠空格，日文用 `Intl.Segmenter('ja')`。

## 7. 資料表（MVP）

```
words(id, lang, lemma, pos, phonetic, def_zh, def_en, sense_idx, def_source,
      attrs_json, example, example_scene,
      status[learning|mastered], fail_count, streak, last_seen, enriched, updated_at)
      UNIQUE(lang, lemma)
edges(id, word_id, type[family|nuance|contrast|collocation], target, target_pos,
      note_zh, source[dict|wordnet|llm], fail_count)  UNIQUE(word_id, type, target)
packs(id, profile, core_word_id, review_word_ids, genre, scene, passage,
      status[ready|served|rejected], model, created_at)
questions(id, pack_id, qtype, stem, options_json, answer, explanation_zh,
          target_word_id, target_edge_id, fingerprint, flagged)
attempts(id, client_uuid UNIQUE, question_id, chosen, is_correct, error_type, answered_at)
lookups(id, client_uuid UNIQUE, lang, raw_word, context_sentence, pack_id,
        status[pending|done|failed], created_at)
batch_runs(id, started_at, finished_at, produced, rejected, notes)
```

狀態規則：答錯 → fail_count+1、streak 歸零、回到 learning、對應邊 fail_count+1；連續答對 3 次且跨 2 天 → mastered；fail_count > 2 → 排入「換場景重寫例句」。

## 8. API 端點

| 端點 | 用途 |
|---|---|
| `GET /health` | Token、SQLite、Ollama 狀態與可用題包數 |
| `GET /packs?profile=&limit=` | 下載 ready 題包供離線快取，下載後標 served |
| `POST /sync` | 批次上傳作答與查詞（client_uuid 冪等） |
| `GET /words?lang=&since=` | 增量下載詞網（節點 + 邊） |
| `POST /jobs/packs` | 手動觸發批次生成 |

## 9. 版本控制

- `.env`（Token）、`*.sqlite`（個人學習紀錄）、下載的字典檔都不進 git。
