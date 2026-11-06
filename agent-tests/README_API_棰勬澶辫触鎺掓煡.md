# API 预检排查

运行 `AVALON_REAL_GAMES=1 bash scripts/run_10_real_games.sh`。如果预检失败，没有任何真实对局会计入。

`latest=$(ls -td "$PWD"/reports/*/ | head -n 1)`

`python scripts/show_preflight_status.py "${latest}events.jsonl"`

#2/#6 共享 DeepSeek 不是错误；只有 API 调用成功才放行。HTTP 400/404/空内容按配置尝试非 Code 备用。403/401/429 或网络故障不会冒充成功。
