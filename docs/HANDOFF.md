# 交接文件（2026-12-13 01:05）

> **規則以 [AGENTS.md](../AGENTS.md) 為準，目前進度看 [STATUS.md](STATUS.md)。** 這份保留各功能的細節和過去的紀錄。

給接手的 AI：先讀 AGENTS.md，再讀這份、`README.md` 和 `docs/design.md`。

## 0. 使用者與溝通方式

- 使用者用**繁體中文（台灣用語）**溝通，回覆也要用繁中。
- 習慣是「**先討論，再動手**」：使用者說「先討論」時只提方案，不要改程式。
- 偏好**一點一點做**（例如 Part 5 先做完，Part 6、7 之後再做）。
- 使用者不熟英文分級等概念，解釋要白話。

## 1. 專案是什麼

個人用的英文學習 App（網狀單字學習 + 多益閱讀練習）。所有東西都跑在使用者自己的機器上：

| 部分 | 說明 |
|---|---|
| Mac mini M4 16 GB | Ollama `qwen2.5:7b`（使用者**拒絕 14B**）、FastAPI + SQLite 伺服器、launchd 排程 |
| Android 手機 | 原生 App（Kotlin + Compose），離線優先，透過 **Tailscale serve**（只限 tailnet 的 HTTPS）連 Mac |
| 字典 | ECDICT（約 77 萬條，轉成台灣繁中），字典事實標 📖，AI 產生的標 🤖 |

- Repo：https://github.com/ARFAmigo/LearnLanguage-local （本機 `~/LearnLanguage`）
- 分支：`feat/scaffold-ecdict`（Part 5 已 commit 在 `a067fe0`）
- PR #1（合併到 main）已開：https://github.com/ARFAmigo/LearnLanguage-local/pull/1 。repo 沒有設定 CI，合併由使用者自己按。

## 2. 安全規則（必須遵守）

- Ollama 只聽 `127.0.0.1:11434`，**絕不暴露到公網**。手機只透過 Tailscale 連 FastAPI，用 Bearer Token 驗證。
- 只用 `tailscale serve`（限 tailnet），**絕不用 Funnel**。
- **不 commit** `server/.env`（Token、伺服器網址）、`server/data/`（SQLite、備份、log）、`android/local.properties`。也**不要印出 Token**。
- 不幫使用者輸入密碼或憑證。
- **不遠端點擊使用者的手機畫面**。只用 `adb install`、`am start`，以及用 `run-as` 讀 `state.json` 來驗證。
- 改資料庫前先備份：`cp server/data/app.sqlite server/data/app.sqlite.bak-<時間>`。

## 3. 已完成並 commit 的功能（c86d74d）

- 伺服器：API 端點、離線同步（`client_uuid` 冪等）、間隔重複複習、字典查詢（`/dict`、`/dict/suggest`）、加入詞卡（`POST /words`）、單字狀態（我會了／還不會）、分級測驗（`/placement`）。
- 資料庫 schema v5（在 `db.connect()` 自動遷移）。**每次遷移後要重啟 API**：`launchctl kickstart -k gui/$(id -u)/dev.learnlang.api`
- 夜間出題（`generator.py`、`batch.py`）：
  - 短文 + Part 5／6／7 各 1 題的題包。
  - 每題都要通過規則檢查和「換順序盲解兩次」。
- 批次時間：
  - 每晚 02:00–06:30，最多 270 分鐘，06:30 一定停。
  - 手機按「今晚出題」時，白天先跑 90 分鐘，剩下的 02:00 繼續。
- 題庫上限：只計算「還沒做的題目」，預設 1000。
- 關係字（`enrich.py`）：詞族、搭配、近義、對比。
- CEFR 單字分級（`levels.py`），推估自 ECDICT。
- Android：今日、閱讀、詞卡（發音、字典、單字網路）、題庫四個分頁，加上分級測驗和設定。

## 4. 進行中：Part 5 獨立練習（已 commit `a067fe0`，品質待改善、手機流程未實測）

### 使用者的需求

- Part 5 題目要多一點。
- 設定裡可以選每次做幾題（5／10／15／20／30），做完再**交卷**看詳解。
- 寫到一半離開，進度要保存。
- Part 6、Part 7 之後再做：使用者同意用「篇」來設定題數，但還沒開始做。

### 已寫好的部分

**伺服器（39 個測試全過）**
- `server/src/learnlang/part5.py`（新）：`Part5Generator` 有三種題型，輪流出題：
  - `form` 詞性：選項是字典裡的變化形。
  - `vocab` 詞彙：模型寫句子，並提議 5 個錯誤選項，最多採用 1 個；其餘從字典挑同詞性、級別相近、中文意思不重疊的字。
  - `grammar` 文法：介系詞、連接詞、關係代名詞、代名詞的選項必須來自固定清單；時態題的四個選項必須都是同一個動詞的形式。
- 存法：每題存成 `genre='part5'`、`passage=''`、只有一題的題包，沿用原本的派送、評分、去重機制。
- `stock.py`：Part 5 有獨立上限，設定鍵是 `part5_cap:{profile}`，預設 300；`stats()` 多了 `part5` 區塊。短文題包的統計已排除 Part 5。
- `batch.py`：順序是關係字 → Part 5 → 短文題包。題包也缺題時，Part 5 最多用 60% 的時間。重複題目（`IntegrityError`）算退件。
- `api.py`：`GET /packs?kind=all|reading|part5`；`/sync` 多收 `part5_cap`。
- `generator.py`：`_explanation_ok` 的最短長度從 20 字降為 10 字。
- `repo.py`：`core_word` 可以是空值（文法題沒有核心字）。
- 新測試：`tests/test_part5.py`，以及 `test_api.py::test_part5_packs_are_fetched_separately`。

**Android（可以編譯，已 `adb install` 到手機，但還沒在手機上實際走過流程）**
- `ui/Part5Screen.kt`（新）：
  - 作答畫面：題號列、上一題／下一題、可以改答案、計時（只算畫面開著的時間）、交卷確認。
  - 成績畫面：分數、用時、逐題顯示正解、每個錯誤選項的原因、解析。
- `Models.kt`：新增 `Part5Session`、`Part5Stock`；`AppState` 多了 `part5Items`、`part5Size`、`part5Session`、`pendingPart5Cap`。
- `Repository.kt`：
  - 分開抓 Part 5；手機最多保留 60 題沒做的（`KEEP_PART5`）和 40 題做完的。
  - 新增 `startPart5`、`updatePart5`、`submitPart5`、`closePart5`。
  - 交卷時才把作答送出；沒作答的題目不送，之後會再出現。
- 畫面接線：
  - 「今日」頁新增 `Part5Card`。
  - 設定裡加「每次練習題數」。
  - 「題庫」頁新增 Part 5 區塊和上限選項（100／300／500／1000）。
  - `App.kt`：Part 5 用覆蓋畫面顯示，點底部分頁會先離開 Part 5 畫面。
- 文件：`README.md` 新增「Part 5 單句填空」段落，`docs/design.md` 新增 Part 5 小節。

### 當下狀態

- API 已用新程式重啟。
- 改之前已備份資料庫：`server/data/app.sqlite.bak-20261213-0100-part5`。
- 背景正在跑腳本 `/private/tmp/claude-501/s/792346619766/scratchpad/seed_p5.py`，產生 12 題真的 Part 5 寫進資料庫，每題大約 20 秒。這個暫存目錄可能被清掉；它做的事等同 `batch.py` 裡的 Part 5 迴圈。
- 今晚 02:00 launchd 批次會第一次自動出 Part 5。

## 4b. 自訂目標分數＋模擬考（2026-12-13，已 commit，手機流程未實測）

**使用者的需求**：目標分數自己調、依分數動態排計畫；一個照多益格式的模考介面（不做 Part 1、不畫答案卡、直接點選項；「已答題目」清單可點回去改答案，再按「回到目前作答」）。

**目標與計畫**（`data/Goal.kt`）
- Coach 新增 `target`（預設 650）、`scores`（使用者輸入的官方或試題本成績，聽力／閱讀各 5–495）、`mocks`（App 模考的原始答對數）。
- `listeningShift()`：有聽讀分數時，依兩科離「目標的一半」的差距，每 50 分移 1 題，最多 ±2 題；沒有分數時，近 30 天的模考聽讀答對率差 15% 以上移 1 題。每天總題數不變。
- `freezePast()`：改目標、記成績、交模考前，先把過去日子的題數存進 `pastTargets`，舊的達標紀錄不會被改寫。
- `goalAdvice()`：依差距和剩餘時數給誠實提醒，明說「不是分數預測」。**App 的正確率不換算多益分數**（官方換算未公開）。
- 介面：規劃 → 週計畫最上面的目標卡；規劃 → 設定可改目標、記錄成績。首頁和規劃頁的「TOEIC 650」改為讀 `target`。

**模考**（`data/Mock.kt`、`ui/MockSession.kt`、`ui/MockScreen.kt`，入口在首頁「模擬考」）
- 四種：迷你（Part 2×5、3/4/6/7 各 1 組、Part 5×10）、聽力半套、閱讀半套、完整。題目不夠時用現有的，畫面會說正式份量是幾題。
- 選題時沒做過的優先，結果會標示有幾題做過。
- 聽力：音檔一路播，每題播完給作答秒數（Part 2 5 秒；Part 3/4 每題 8 秒），不能暫停；回頭改答案時音檔不停，「回到目前作答」回到正在播的題目。Part 2 只聽不印題目，選項 A–C。
- 閱讀：每題 45 秒合併倒數，可自由回頭改，時間到自動交卷。
- 交卷：寫入 `coach.log`（和平常練習同一套弱點統計）、`coach.mocks`（影響計畫比例），Part 5 答案照常上傳。考到一半離開會放棄，不留紀錄（模考狀態只存在記憶體）。
- 測試：`GoalMockTest.kt`（7 項）。Android 共 40 項通過。

## 4c. UI 第一階段（#4，2026-12-14，PR 待審）

- 分頁改為 **今日／練習／詞卡／進度**。原本的「題組」「閱讀」併入「練習」的子頁（`ui/PracticeScreen.kt`）；「規劃與進度」變成「進度」分頁；「題庫」從右上角設定進入。
- 今日三步驟（邏輯在 `data/Today.kt`，畫面在 `ui/TodayScreen.kt`）：單字回想（到期最多 5 張，沒有就略過）→ 主練習（照計畫題數）→ 單數日中翻英 1 句／雙數日回顧今天最沒把握的 Part 5 題。只有一個開始／繼續按鈕；三步完成顯示今日完成摘要，不追加任務。回顧完成記在 `Coach.reviewedDays`。
- 頂部顯示「近 7 天練了 N 天」，不做會歸零的連續天數。不做經驗值、等級、徽章、休息券（#2 的結論）。
- 週比較在任一週新題少於 20 題時，只顯示答對題數。

## 5. 接手後第一件事（依序）

1. **Part 5 出題品質**：#3 已改善（多益常用字清單 `server/profiles/en-toeic-words.txt`、字族詞性題、題幹洩漏與答案重複檢查）。下面是當初的問題紀錄。檢查草稿：
   ```bash
   sqlite3 server/data/app.sqlite "SELECT p.title, q.stem, q.options_json, q.answer FROM packs p JOIN questions q ON q.pack_id=p.id WHERE p.genre='part5' ORDER BY p.id DESC LIMIT 20"
   ```
   試出來的題目已經看到幾個問題：
   - **詞性題的核心字不適合**：例如核心字 `suite`，產生了 "complies ____ the suit"。可以考慮詞性題只挑有多種詞性變化的字。
   - **詞彙題答案和空格的詞性不合**：例如 "might ____ if not properly tested"，答案卻是形容詞 *dangerous*。要加檢查：空格前是 to、助動詞時答案必須是動詞，冠詞後必須是名詞或形容詞，或者讓盲解更嚴格。
   - **文法題可能一題兩解**：例如 "Our contract ____ the delivery date"，regarding 和 concerning 可能都對。可以考慮排除意思相近的選項組合，例如 regarding/concerning、although/though。
   - 之前試跑：8 題約 5 題通過；詞彙題的錯誤選項有時太簡單（例如 doze、marry）。
2. **讓使用者在手機上試用**（不要代點手機）：打開 App → 按重新整理 → 「今日」頁的「Part 5 單句填空」→ 開始練習 → 交卷。再用 `adb shell run-as dev.learnlang.app cat files/state.json` 確認 `part5Session` 和 `answers` 的狀態。
3. 品質修好、手機試過後再 **commit 並 push** 到 `feat/scaffold-ecdict`。commit 前先檢查沒有 `.env`、資料庫、Token。PR #1 會自動更新。
4. 明早看夜間批次的結果：`server/data/logs/batch.log` 裡的「完成：Part 5 N 題（退件 M）…」。

## 6. 之後的路線（使用者已同意方向，尚未開始）

- **Part 6**：一篇短文 4 個空格（現在每篇只挖 1 個空），題數用「篇」設定。
- **Part 7**：一篇文章 2～3 題。
- 現有的舊題包暫時留在「閱讀」頁。
- 其他提過但使用者還沒決定的：場景擴充到約 10 種（目前只有 3 種，在 `server/profiles/en-toeic.toml`）、「這題有問題」回報按鈕、級別自動調整。

## 7. 常用指令

```bash
cd ~/LearnLanguage/server
uv run pytest -q                                   # 測試（需要 data/dict_en.sqlite）
uv run python scripts/run_batch.py --force -n 1    # 立刻出題（測試用）
tail -f data/logs/batch.log
launchctl kickstart -k gui/$(id -u)/dev.learnlang.api   # 重啟 API
./scripts/install_launchd.sh                       # 重新安裝兩個 launchd 服務

cd ~/LearnLanguage/android
JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home ./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

- Android 需要 JDK 17。debug 版在**編譯時**從 `../server/.env` 讀取 `API_TOKEN` 和 `APP_SERVER_URL`，不會寫進原始碼。
- 健康檢查：`curl http://127.0.0.1:8000/health` 回 401 是正常的（需要 Token）。

## 8. 踩過的坑（別再踩）

- 7B 模型一次處理大的 schema 很容易失敗：要拆成小而平的 schema，一次只問一件事。
- 正解位置、要挖空的轉折詞、選項，這類需要準確的事都交給 Python，不要讓模型決定。
- Part 5 的副詞、所有格、被動、動名詞、比較級：讓模型只寫一個含指定片語的句子，空格、選項、解析由 `part5.py` 產生，通過率從約三成變成六成以上。題目的 `title` 是細分類（`part5_topics.py`），手機靠它挑弱點題。
- 模型會寫中文短文、把轉折詞加上括號、說明寫成英文：都要用規則檢查擋下。
- 要設 `num_predict` 上限、單次請求 180 秒、每組 6 分鐘的時間限制，否則一次批次可能卡住半小時以上。
- 資料庫 schema 改了但 API 沒重啟，會回 500。
- 詞卡新增欄位時要更新 `updated_at`，手機才會重新下載單字。
- 7B 模型不會出 Part 6 填空題（選項會變成閱讀理解）：讓模型只寫整封信，由 `part6.py` 挖空格和產生選項。選句題的錯誤選項要**指定不相干的主題**；只叫它「寫錯的句子」，會寫出週一／週二這種文章裡分不出對錯的句子。
- 問模型「這題對不對」抓不到錯題：#33 人工看 538 題，有 123 題答案錯，全都通過了盲解和單一答案檢查。改成把答案填進句子、請模型**校稿**（不告訴它這是題目），答案被換掉或後面被加字就退掉，再加上 `part5_checks.py` 的詞形規則。用這批題目回測，抓到 123 題中的 94 題；好題抽 120 題，誤擋 19 題。
- 題目下架（`retired`）後，用同一句當例句的複習卡會跟著隱藏；每晚由 `repo.refresh_review_cards` 換成同一個字的好題目，沒有好題目的字會優先出題。
