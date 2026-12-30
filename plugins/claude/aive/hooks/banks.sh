#!/bin/sh
# Hands a Claude Code hook's JSON (stdin) to `aive memory hook claude <event>`. It never fails and never prints anything but the
# command's own answer: what goes wrong is in the log below. Work the session need not wait for goes on in a process of its own,
# because the host gives a session's last hook little more than a second.
event=$1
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

case "$event" in
  start | prompt)
    printf '%s' "$input" | aive memory hook claude "$event" 2>>"$log"
    ;;
  stop)
    # Most turns end without the command, and starting a program for each would be waste.
    case "$input" in
      */remindme*) ;;
      *) exit 0 ;;
    esac
    printf '%s' "$input" | nohup aive memory hook claude "$event" >>"$log" 2>&1 &
    ;;
  sync | agent | end)
    if command -v setsid >/dev/null 2>&1; then
      printf '%s' "$input" | nohup setsid aive memory hook claude "$event" >>"$log" 2>&1 &
    else
      printf '%s' "$input" | nohup aive memory hook claude "$event" >>"$log" 2>&1 &
    fi
    ;;
esac
exit 0
