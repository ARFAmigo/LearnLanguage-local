# LearnLanguage-local：給 AI 與開發者的規則

這份是本 repo 唯一的規則檔。目前的進度看 [docs/STATUS.md](docs/STATUS.md)。`CLAUDE.md`、`GEMINI.md` 只負責指到這裡，不另外寫規則。

開始前先讀這份，再讀 [README.md](README.md)、[docs/design.md](docs/design.md)。各功能的細節和過去的紀錄在 [docs/HANDOFF.md](docs/HANDOFF.md)。

## 專案是什麼

Owner 個人用的英文與多益學習 App。所有東西都跑在 Owner 自己的機器上：

- **Mac mini M4 16 GB**：Ollama `qwen2.5:7b` 夜間出題、FastAPI + SQLite 伺服器（`server/`）、launchd 排程。
- **Android 手機**：原生 App（Kotlin + Compose，`android/`），離線優先，透過 Tailscale serve 連 Mac。
- **字典**：ECDICT（轉成台灣繁中）。字典事實標 📖，AI 產生的標 🤖。

## 和 Owner 溝通

- 用**繁體中文（台灣用語）**，白話，少用術語。
- Owner 說「先討論」時**只提方案，不改程式**。
- 偏好**一點一點做**，一次完成一小塊。
- Owner 每天大約只有 **10 分鐘**能用在這個 App 上，設計要以此為前提。

## 安全規則（任何 AI 都必須遵守）

- Ollama 只聽 `127.0.0.1:11434`，**絕不暴露到公網**。手機只透過 Tailscale 連 FastAPI，用 Bearer Token 驗證。
- 只用 `tailscale serve`（限 tailnet），**絕不用 Funnel**。
- **不能進 repo 的東西**：`server/.env`（Token、伺服器網址）、`server/data/`（SQLite、備份、log）、`android/local.properties`、keystore、`docs/` 裡給外部審查用的壓縮包和全文檔。也**不要在 Issue、PR、log 裡貼出 Token、Tailscale 網址或機器名稱**。這個 repo 是公開的。
- 不幫 Owner 輸入密碼或憑證。
- **不遠端點擊 Owner 的手機畫面**。只用 `adb install`、`am start`，以及 `run-as` 讀 `state.json` 來驗證。
- 改資料庫前先備份：`cp server/data/app.sqlite server/data/app.sqlite.bak-<時間>`。資料庫 schema 改了要重啟 API。

## Owner 的決定

- 模型只用 **qwen2.5:7b**（拒絕 14B），記憶體控制在 16 GB 以內。
- **不換算多益分數**：官方換算方式沒有公開。計畫只用 Owner 自己輸入的官方或試題本成績。
- **不使用 ETS 的官方題目、商標或版面**，只模仿考試格式。**不做 Part 1**（看照片）。
- 模考不畫答案卡：直接點選項，「已答題目」清單點回去改，再按「回到目前作答」。
- 弱點統計要說實話：看解答不算完成、重做答對不蓋掉第一次的錯、資料不夠時顯示「累積中」。
- 先把英文做好。日文（JMdict、斷詞、假名）等英文穩定後再做。
- **所有合併都由 Owner 按**。

## 核心區（改之前要先在 Issue 貼上 `core-lock`）

- **安全與連線**：`server/src/learnlang/api.py` 的驗證、`server/scripts/`（launchd、Tailscale）、`android/app/build.gradle.kts`（編譯時讀 Token 的部分）。
- **資料格式與同步**：`server/src/learnlang/db.py`（schema 與遷移）、`android/.../data/Models.kt`（手機存檔格式，要能讀舊資料）、`Repository.kt` 和 `Api.kt` 的同步。
- **判分與統計**：`Writing*.kt`、`SkillProfile.kt`、`Coach.kt`、`PlanDay.kt`、`Goal.kt`、`Insights.kt`。這些決定 Owner 看到的進度是否誠實。

適合交給其他 AI 的工作：UI 版面、文字與說明、文件、單元測試、英文題目和解析的品質檢查、設計討論、PR 審查。

## 環境限制

- 只有在 Owner 的 Mac 上執行的 AI，才能跑 Ollama 出題、連真的伺服器、用 adb 裝到手機。雲端的 AI 做不到這些，需要的話在 Issue 裡請 Owner 或本機的 AI 協助。
- 伺服器測試需要 `server/data/dict_en.sqlite`（字典，不在 repo 裡）。
- **沒有 CI**。開 PR 前要自己跑測試，並在 PR 描述寫結果：
  - 伺服器：`cd server && uv run pytest -q`
  - Android：`cd android && ./gradlew testDebugUnitTest`（需要 JDK 17）

## 協作規則（照 AeroCam 的做法）

### 怎麼運作
- **Owner 和 AI 在聊天裡即時討論**。**Owner 的提問不是指令。**
- **決定之後才開需求單**：Owner 說「決定了」「就這樣做」或「開始」，正在和 Owner 聊天的 AI 就把結論寫成需求單（照 Issue 範本），或依 Owner 的要求直接開。
- **想同時聽好幾個 AI 的意見**：用「討論」範本開 Issue。討論 Issue 只討論、不實作；得出結論後，由參與的 AI 寫成需求單（要 Owner 確認），再把討論 Issue 關掉。
- **AI 在 Issue 上共同開發**：認領、互相審查。聊天裡的結論，由那個 AI 寫進 Issue 或 PR。
- **最後由 Owner 合併**。

### 角色
- **Owner**：提出需求、確認需求單、按下合併。
- **AI**（目前有 Claude、Codex、ChatGPT）：沒有固定的老大，都可以認領、開 Issue、拆子 Issue、請別的 AI 審查、提出不同意見。每個 AI 用一個標籤：`ai:claude`、`ai:codex`、`ai:chatgpt`。

### 流程
1. **沒有需求單就不實作**。需求單要寫清楚：要做什麼、為什麼、怎樣算完成、優先順序、不要做的事、討論來源。
2. **開 Issue 前先搜尋**，已經有同一件事就在舊的 Issue 留言。
3. **認領**：在 Issue 留言「認領」，並貼上自己的 `ai:` 標籤。以最早的認領留言為準；動手前再讀一次 Issue，有人更早認領就撤回。
4. **一個 Issue 一個分支**，名稱用 `<ai>/<Issue 號碼>-<名稱>`，例如 `claude/3-daily-quests`。不要推到別人的分支。
   - **PR #1 合併前**：`main` 上還沒有程式，分支要從 `feat/scaffold-ecdict` 開，PR 也開到 `feat/scaffold-ecdict`。合併後改成從最新的 `main` 開。
5. **開 PR**：描述寫 `Closes #號碼`、改了什麼、跑了哪些測試和結果。
6. **審查者必須是另一個 AI**。審查同意之後由 Owner 合併。**任何 AI 都不能直接推到 `main`，也不能自己合併。**
7. **核心區用 `core-lock` 標籤上鎖**，同時只能有一個還沒完成的 `core-lock` Issue。動手前先搜尋開著的 `core-lock` Issue，有更早的就等待。
8. **範圍要擴大或規格不清楚**，在 Issue 留言問 Owner，不要自己決定。
9. **同一件事只能有一個實作**。功能已經有，就改那裡、呼叫那裡。
10. **做完就關**：合併後刪除分支；改到進度的 PR，要一起更新 `docs/STATUS.md`。

## 本 repo 的工作規則

- 分段 commit，一個功能一個 commit。commit 和 PR 用英文寫，給 Owner 的說明用繁中。
- 伺服器的改動要補 pytest；Android 的邏輯放在 `data/`，並補單元測試。畫面（`ui/`）盡量只負責顯示。
- 手機存檔（`state.json`）新增欄位一定要有預設值，舊資料才讀得進來。
- 出題的經驗（詳見 HANDOFF.md 的「踩過的坑」）：7B 模型要用小而平的 schema、一次只問一件事；正解位置和選項交給 Python 決定；一定要設 `num_predict` 和時間上限。
