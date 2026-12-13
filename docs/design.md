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
- 核心字湊不滿四種字形時改出詞彙題。詞彙題用助動詞、常見不定詞片語和冠詞初篩答案詞性，每個錯誤選項的中文解析都要提到該英文選項。
- 文法題排除容易雙解的組合（如 regarding 和 concerning）。三種題型都會檢查常見的多句格式，再換順序盲解兩次。這些規則只能降低雙解和語病的機率。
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

## 12. 650 分學習計畫與獨立審題（2026-12-13）

- Android 的 Coach 存在手機 state.json，首次啟用預設 90 天、每天約 10 分鐘。規劃表可調整週期和份量、暫停順延。學習成果只追蹤新版交卷的 Part 2、5，包含重練，不換算成多益分數。換機或清除資料前需另備份。伺服器只收原本的首次作答與 Part 5 問題回報。
- Part 2 使用 assets/listen.txt 的 15 道原創題及 res/raw/p2_0.wav 到 p2_14.wav 的個人用 Mac 系統語音，依交卷題數輪替。不要任意調換編號或公開散布音檔。字稿欄位依序為問題、三個回答、正解、解析。
- 原創 Part 5 在 server/scripts/coach_seed.py，依 slug 去重。弱點優先挑不同句子、同考點，再回原題。新題耗盡時可重做。新題的 title 用作考點，交卷後顯示。
- 夜間批次將 Part 5、閱讀草稿寫入 settings 的 candidate: 前綴，預留庫存空間。批次產量包含待審，未審不進 packs。關係字仍走原先 enrich 流程。
- 在 server 執行 .venv/bin/python scripts/review_candidates.py --limit 10 查看。逐題核對英文自然、單一正解、干擾選項、繁中詳解與原文依據，閱讀題整包通過才能發布。用 --approve 後接完整 key 或 --reject 後接完整 key，工具在變更前備份。發布後才會建立複習卡。任何疑慮保留待審。
- Part 5 回報會離線保存，後續同步讓伺服器停用題目。同步同時移除對應舊題幹的複習卡快取，保留資料庫歷史。

## 13. 題組補充與週報

- 每晚在原批次的鎖內，Part 2、3、4、6、7 各試出一組，每種待審達 5 組就暫停。英語出題、正反順序盲解、繁中解析分開，規則擋下重複正解和跨題數字提示。新題型生成的時間預算為 20 分鐘以內（檢查在每次推論之前）。Part 5 與短文沿用原批次。題庫頁的今日試出數採排程紀錄，不含另行抽樣測試。待審、已發布與退件是全部題型的審核統計。
- server/scripts/stage_extension.py 可載入 seed/extension.txt 自編草稿。所有草稿都要另行核對，沿用 review_candidates.py 操作，沒有獨立審核就不發布。聽力發布時以 Mac 的 say 產生個人用 WAV，放在資料庫旁的 audio/。備份與搬遷時需一併保存。/sync 提供發布清單，/audio/{ident} 需相同驗證。Android 僅下載缺少的檔案，完成後才加入練習。
- App 的「今日」按最近 7 天同一題最後一次表現分聽力與閱讀選出優先複習的考點，錯誤與沒把握合計除以樣本數加 3，減少單題造成的偏移。短題優先回顧、題組優先續做或選未做過的同類題。3 分鐘模式保留短題。
- 「規劃與進度 → 進度表」比較近 7 天和前 7 天。手機上相同題號只有第一次列入新題，重做列入重練。各週至少 5 道新題才顯示正確率差異，題目難度未校準，不能換算多益分數。紀錄限本機。

## 14. 題庫與精聽

- 「我的題庫」依手機離線可用內容顯示未練與總量，排除停用及已回報項目。「出題紀錄」的近 24 小時發布量以伺服器審核時間計，與手機未練數分開。「管理」可調整上限。
- 文法短課可展開例句與自測，部分考點可以連到同類 Part 5，最多 3 題。Part 5 產生器檢查部分情態助動詞和不定詞後的動詞變化，查字典時納入同字不同詞性。規則無法確認所有語意及解析，仍需發布前審核。
- Part 2–4 交卷後可逐句精聽、收藏和跟讀。逐句使用 Android 離線英文語音，與整段錄音可能不同。選擇錄音時才要求麥克風權限，每次最多 20 秒，存於本機快取，切句或關閉時刪除，不上傳、不評分。

## 15. 中翻英第一版

- 「今日」自計畫第 1 天起隔天優先推薦一句，有未結束的 Part 5 時仍可從自主練習進入。「題組」常駐入口。每日每完成一句最多抵當天一題閱讀，達閱讀上限後不再折抵。完成練習不代表答對，閱讀正確率與單字排程都不受影響。
- 40 句自編教材分 8 類，在 Writing.kt 以穩定的類別和序號辨識。擴充時保留舊 ID。先挑沒做過的句子，優先練到期單字及兩天前需要協助的句型。原形、搭配、詞組和單字排序都能離線使用，發音需手機已安裝英文語音。
- 英文比對會忽略大小寫、逗點、句尾標點與多餘空白。只依已列出的答案、指定錯句判定。其餘可將原文留在本機，於「規劃與進度 → 進度表」對照和移除。每次顯示最近十筆，移除後能看更早的。造句紀錄只上傳題號、日期、語言、首次與最後結果類別、提示等級、耗時、識別碼等資料，不傳原文。伺服器以 UUID 去重，目前不提供換機還原造句紀錄。日文僅預留語言、讀音、可省略片段與比對入口。
- 筆記及學習證據保存在手機。無提示代表沒用 App 提示，不能證明鍵盤沒自動修正。未做自動升降級。

### 本機品質檢查

在 server 目錄執行下列命令。前兩行是獨立的模型測試，不會更新學習資料。第三行匯出候選教材，請使用新檔名。最後一行讀取一份或多份離線意見，核對完整 key 與 SHA-256，僅印出對照結果。沒有自動送外部服務、發布或退件。

```sh
.venv/bin/python scripts/check_writing.py
.venv/bin/python scripts/check_writing.py --explain
.venv/bin/python scripts/exchange_review.py --limit 20 --export data/review-drafts.json
.venv/bin/python scripts/exchange_review.py --import-review data/opinion-a.json data/opinion-b.json
```

2026-12-13 在本機 qwen2.5:7b 以 10 個中文句意、每句 6 個自編譯文實測。直接分類全判 grammar，符合預設標籤 15/60。先給簡短理由再分類為 48/60，分項為合理譯文 24/25、文法 12/15、語意 8/10、拼字 4/10。兩次提示、格式與輸出上限不同，無法從此測試推論單一因素的效果。此測試不代表真實作答準確率，Qwen 未接上造句判分。

## 16. 中翻英詳解與依考點選題

- 中翻英僅對符合已知錯句的輸入指出具體詞形修正。排序會對照兩種示範順序，找最長的相同開頭，重試時只拿掉有差異及後續的部分。其他譯法仍可保留待核對。句型拆解與對比例句可展開。
- 「今日 → 文法與搭配詞」的 12 堂短課各有 4 題，每次作答立即在手機記錄結果，選下一題或重開時接續。做完一輪後重練同組。Part 5 詳解裡的相同短課共用進度。「優先補弱」前兩題按近期失誤比例平滑後排序，並參考同名多益考點，第三題練不同且較少做的單元。舊版只有看答案，無法回推作答紀錄。
- 「規劃與進度 → 進度表 → 強弱分析」按考點看最近最多 12 筆。少於 3 筆先顯示累積中，其後低於 60% 顯示加強，80% 以上顯示擅長。這是練習排序的初始設定，不等於正式程度測量。多益採不同題號的最近一次作答，過濾停用與回報題。中翻英另看無提示完成比例，排除首次或最終待核對。
- 首頁 Part 5 優先考點的排序分數為（錯題數＋答對但沒把握題數 × 0.5）÷（題數＋3）。只顯示有可練題目的考點，優先取同類新題，再取舊錯題、沒把握題、其他舊題，最多 3 題。未交卷時先續做。一般練習也會調整新題排序。這是從手機已下載題庫選題，未改動伺服器的出題或審核方式。
