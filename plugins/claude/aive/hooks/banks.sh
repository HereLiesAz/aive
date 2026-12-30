#!/bin/sh
# Hands a hook's JSON (stdin) to `aive memory hook <host> <event>`; every host's plugin has this one script. It never fails and never
# prints anything but the command's own answer: what goes wrong is in the log below. Work the session need not wait for goes on in a
# process group of its own: hosts give a session's last hook a few seconds at most, and Codex ends what a hook left in its group.
host=$1
event=$2
input=$(cat)
folder="${HOME}/.aive/memory-git"
log="${folder}/hooks.log"

if ! command -v aive >/dev/null 2>&1; then
  if [ "$event" = start ]; then
    printf '%s\n' '{"systemMessage":"Memory is not being kept: the aive command is not on your PATH."}'
  fi
  exit 0
fi

(umask 077 && mkdir -p "$folder" && touch "$log") 2>/dev/null || log=/dev/null

apart() {
  held=$(mktemp "${folder}/hook-XXXXXX" 2>>"$log") || return 0
  printf '%s' "$input" >"$held"
  if command -v setsid >/dev/null 2>&1; then
    new=setsid
  else
    # macOS has no setsid; there a job of a shell with job control has a group of its own.
    new=
    set -m
  fi
  nohup $new sh -c 'exec <"$1" && rm -f "$1" && shift && exec aive memory hook "$@"' sh "$held" "$host" "$event" </dev/null >>"$log" 2>&1 &
  # It took its input, so it is in its own group by now.
  while [ -e "$held" ] && kill -0 $! 2>/dev/null; do sleep 0.02; done
}

case "$event" in
  start | prompt)
    printf '%s' "$input" | aive memory hook "$host" "$event" 2>>"$log"
    ;;
  stop)
    # Most turns end without the command, and starting a program for each would be waste.
    case "$input" in
      */remindme*) apart ;;
    esac
    ;;
  sync | compact | agent | end)
    apart
    ;;
esac
exit 0
