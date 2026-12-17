# LearnLanguage-local

個人用、本地優先的網狀語言學習 App：手機（PWA → KMP）透過 Tailscale 連回 Mac mini，由本機 Ollama 在夜間生成題包。設計細節見 [docs/design.md](docs/design.md)。

## 後端（server/）

需要 [uv](https://docs.astral.sh/uv/)（`brew install uv`）。

```bash
cd server
uv sync

# 1. 下載 ECDICT（MIT，約 63 MB）並匯入成 data/dict_en.sqlite
mkdir -p data/raw
curl -L -o data/raw/ecdict.csv https://raw.githubusercontent.com/skywind3000/ECDICT/master/ecdict.csv
uv run python scripts/import_ecdict.py

# 2. 查字測試
uv run python -m learnlang.dictionary decided invoice postponed
```

```bash
# 3. 建立主資料庫並載入人工題包（--check 只檢查不寫入）
uv run python scripts/load_gold_packs.py

# 4. 設定 Token：複製 .env.example 成 .env，把 API_TOKEN 換成隨機字串
python3 -c "import secrets; print(secrets.token_urlsafe(32))"

# 5. 啟動 API（只綁本機；手機之後透過 tailscale serve 連進來）
uv run uvicorn learnlang.api:app --host 127.0.0.1 --port 8000

# 測試
uv run pytest -q
```

常駐執行（開機自動啟動、掛掉自動重啟）：

```bash
brew services start ollama          # Ollama 常駐；不出題時不載入模型
./scripts/install_launchd.sh        # API 常駐（log 在 data/logs/api.log）
./scripts/install_launchd.sh uninstall
```

改了伺服器程式後，重跑 `./scripts/install_launchd.sh` 就會重新啟動。

API 文件：伺服器啟動後打開 http://127.0.0.1:8000/docs（需在右上角 Authorize 填入 Token）。

`data/`、`.env` 不進 git。

## Android App（android/）

**一鍵建置並安裝**：Mac 雙擊 `install-android.command`，Windows 雙擊 `install-android.bat`。腳本會自己找 JDK 17 和 Android SDK（裝 Android Studio 就有），建置 APK；手機用 USB 接上並允許 USB 偵錯時會順便安裝並開啟 App。
- 換一台電腦建置時，簽章會不同，不能直接覆蓋手機上的 App。把原本電腦的 `~/.android/debug.keystore`（Windows：`%USERPROFILE%\.android\debug.keystore`）複製過去即可；腳本不會自動解除安裝。
- 沒有 `server/.env` 的電腦（例如 Windows）建出來的 App 不內建連線設定：更新安裝沿用手機上原本的設定，全新安裝要在 App 設定裡輸入。

需要 JDK 17（Android Studio 內建的 JDK 25 太新，Gradle 8.11 不支援）：`brew install openjdk@17`。
Debug 版會在建置時從 `server/.env` 讀入 Token，不用手動輸入。

```bash
cd android
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
./gradlew :app:assembleDebug

# USB 連線開發：讓手機的 127.0.0.1:8000 連到 Mac 的 API
adb reverse tcp:8000 tcp:8000
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### 夜間出題（qwen2.5:7b）

**開始／停止出題**：Mac 空閒時可以手動開始，按停止就停（做完目前那一題）；最多 4 小時、最晚 06:30。停止不影響當晚 02:00 的出題。

**今晚不出題**：Mac 要跑別的程式過夜時按這個，今晚 02:00–06:30 整段不出題（正在出的做完那一題就停），隔天自動恢復；反悔按「恢復今晚出題」。

- 手機：右上角齒輪 →「題庫、出題上限與夜間批次」→「出題紀錄」分頁的「開始出題／停止出題／今晚不出題」。
- Mac：雙擊 `generate-questions.command`，選 1 開始、2 停止、3 看出題紀錄、4 今晚不出題、5 恢復。也可以直接執行 `uv run python scripts/batch_control.py start|stop|skip|resume|status`。
- Mac 記憶體剩不到 35%（例如開著 Android Studio）時不會開始，會說明原因。

```bash
cd server
uv run python scripts/run_batch.py --force -n 1   # 立刻出 1 組（測試用）
tail -f data/logs/batch.log                        # 看出題紀錄
```

`dev.learnlang.batch` 每 15 分鐘檢查一次，只有在以下情況才會真的執行：

- 每晚 02:00–06:30（最多 270 分鐘，06:30 一定停）：把「還沒做的題目」補到上限（預設 1000，App「題庫」頁可改 300／1000／2000／不限），到上限就只補關係字。
- 手機按了「今晚出題」：Mac 可用記憶體 ≥ 35% 就先出 90 分鐘，剩下的 02:00 繼續。
- 手機只保留最多 20 組沒做完的題包和 30 組做完的，題庫本身留在 Mac。

每組最多 6 分鐘，跑完立刻把模型從記憶體卸載。每題都要通過規則檢查和「換順序盲解兩次」，不合格的整組退件。

同一個批次也會幫詞卡補「關係字」（詞族、搭配、近義、對比，標 🤖）：詞族只能從字典裡同字首的真實單字挑選，中文說明直接取字典釋義，例句必須真的用到該字，不合格的會丟掉。只補關係字可以執行 `uv run python scripts/run_batch.py --force -n 0`。

### Part 5 單句填空

- 和短文題包分開出題、分開計算：每題一個獨立句子，不用讀短文。
- 題型輪流出：**詞性**（四個選項是字典裡同一個字的變化形）、**詞彙**（同詞性、意思不重疊的字，由字典把關）、**文法**（介系詞、連接詞、關係代名詞、代名詞、時態；選項只能從固定清單挑）。
- 每晚先出 Part 5（題包也缺題時最多用 60% 的時間），再出短文題包。Part 5 有自己的上限（預設還沒做的保持 300 題，「題庫」頁可改 100／300／500／1000）。
- App「今日」頁按「開始練習」：一次做幾題在「設定 → 每次練習題數」選（5／10／15／20／30）。作答時不顯示答案、可以前後切換修改，**交卷**後才看分數、每個選項錯在哪裡和解析。沒交卷就離開會保存進度；沒作答的題目不計分，之後會再出現。
- 手機最多保留 60 題還沒做的 Part 5，做完同步時自動補。

### 多益常考字標記（🔥／⭐）

Part 5 解答頁、詞卡清單和單字頁會標出多益常考的字：🔥 常出現（TSL 排名 1–400）、⭐ 會出現（401–1250）。不在表上的字不標，多半是 meeting 這類一般常用字（TSL 刻意不收），或是少見字。

- 字表：`android/app/src/main/assets/toeic_tsl.txt`，來自 [TOEIC Service List 1.2](https://newgeneralservicelist.com/toeic-service-list)（Browne & Culligan），授權為 [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/)。這個檔案照同樣授權提供。
- 自己的單字書：把字放進 `android/app/src/main/assets/toeic_book.txt`，一行一個 `單字 等級`（3 = 🔥、2 = ⭐、1 = 不標），重新建置後，書上的分級優先。這個檔案已經列在 `.gitignore`，不會進 repo。

### 分級（CEFR A1～C2）

- 第一次使用時在 App 做 20 題單字分級測驗（題目全部來自 ECDICT，不經過 AI）。
- 單字級別是用 ECDICT 的考試標籤、字頻、牛津核心字推估的（官方 CEFR 字表有版權），匯入字典時會自動計算；舊的字典檔可以執行 `uv run python scripts/add_levels.py` 補上。
- 夜間出題會挑你的級別和高一級的單字，並依級別控制短文難度。級別可以在 App 設定裡手動改。

### 透過 Tailscale 連線（不需要 USB）

Mac 和手機都安裝 Tailscale 並登入同一個帳號，第一次需要在 Tailscale 帳號開啟 Serve。之後：

```bash
# 只開放給自己的 tailnet（不是 Funnel，不會公開到網路）
/Applications/Tailscale.app/Contents/MacOS/Tailscale serve --bg --https=443 http://127.0.0.1:8000
```

在 `server/.env` 設定 `APP_SERVER_URL=https://<Mac 名稱>.<tailnet>.ts.net`，Debug 版 App 就會預設連這個網址；在 App 設定裡手動輸入的網址會優先使用。App 預設每 3 小時在背景同步一次。
