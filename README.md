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

API 文件：伺服器啟動後打開 http://127.0.0.1:8000/docs（需在右上角 Authorize 填入 Token）。

`data/`、`.env` 不進 git。
