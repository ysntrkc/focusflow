# FocusFlow CLI (`ff.py`)

`tools/ff.py` is a single-file Python 3 CLI (standard library only) for reporting experiment runs
and writing word counts to FocusFlow. Create a personal API token under **Ayarlar → Asistanlar**
(Settings → Assistants) with `runs:write` and/or `words:write`, then configure:

```bash
export FOCUSFLOW_URL="https://focusflow.ysntrkc.dev"
export FOCUSFLOW_TOKEN="ff_pat_..."
```

Wrap a training script so it reports start, 5-minute heartbeats, exit status, and optional JSON
metrics without delaying or failing the command (the token is stripped from the child environment):

```bash
python3 tools/ff.py run --name train-model --project Tez --metrics-file out/metrics.json -- \
  python3 train.py --epochs 100
```

For workflows that cannot be wrapped, use the manual subcommands:

```bash
RUN_ID=$(python3 tools/ff.py run start --name train-model --project Tez)
python3 tools/ff.py run metrics "$RUN_ID" --metric val_ssim=0.71
python3 tools/ff.py run finish "$RUN_ID" --status SUCCEEDED
```

Record a thesis word count from `texcount`:

```bash
WORDS=$(texcount -total -sum -brief main.tex | awk -F: '{print $1}' | tr -d ' ')
python3 tools/ff.py words --project Tez --source texcount "$WORDS"
```
