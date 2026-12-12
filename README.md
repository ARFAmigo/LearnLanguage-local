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

`data/`、`.env` 不進 git。
