package org.openkaryon.karyoforge.remote;

import java.util.UUID;

final class SshScripts {
    private SshScripts() {}
    private static final String CHANNELS = "exec 3>&2\nexec 2>/dev/null\n";

    private static String header(String cwd, String id) {
        if (!UUID.fromString(id).toString().equals(id)) throw new IllegalArgumentException("Invalid SSH execution ID.");
        String parent = RemoteShellArguments.directory(cwd).replaceAll("/+$", "") + "/.karyoforge-runs";
        return "umask 077\ncwd=" + RemoteShellArguments.quote(cwd) + "\nparent=" + RemoteShellArguments.quote(parent)
                + "\ndir=" + RemoteShellArguments.quote(parent + "/ssh-" + id) + "\ntoken=" + RemoteShellArguments.quote(id)
                + "\ncd \"$cwd\" || { printf '%s\\n' 'Cannot enter the remote working directory.' >&3; exit 125; }\n" + COMMON;
    }

    private static final String COMMON = """
            fail() { printf '%s\\n' "$*" >&3; return 125; }
            owner() {
                [ ! -L "$parent" ] && [ ! -L "$dir" ] && [ ! -L "$dir/owner" ] &&
                    [ -f "$dir/owner" ] && [ "$(cat "$dir/owner")" = "$token" ]
            }
            prepare() {
                [ ! -L "$parent" ] || return 125
                mkdir -p -- "$parent" || return 125
                if mkdir -m 700 -- "$dir" 2>/dev/null; then
                    printf '%s\\n' "$token" > "$dir/owner" || return 125
                else
                    n=0
                    while ! owner && [ "$n" -lt 20 ]; do sleep 0.05; n=$((n+1)); done
                fi
                owner || fail 'The SSH execution receipt owner differs.'
            }
            terminal() {
                [ ! -L "$dir/exit" ] && [ -s "$dir/exit" ] || return 1
                read -r code extra < "$dir/exit" || return 1
                case "$code" in ''|*[!0-9]*) return 1;; esac
                [ -z "$extra" ] && [ "$code" -le 255 ]
            }
            identity() {
                [ ! -L "$dir/pid" ] && [ -s "$dir/pid" ] || return 1
                read -r p tick boot mark extra < "$dir/pid" || return 2
                case "$p:$tick" in *[!0-9:]*|:*|*:) return 2;; esac
                [ "$p" -gt 1 ] && [ "$mark" = "$token" ] && [ -z "$extra" ] || return 2
                [ "$(cat /proc/sys/kernel/random/boot_id)" = "$boot" ] || return 2
                [ -r "/proc/$p/stat" ] || return 1
                read -r stat < "/proc/$p/stat" || return 1
                fields=${stat##*) }
                set -- $fields
                [ "$#" -ge 20 ] && [ "$3" = "$p" ] && [ "$4" = "$p" ] && [ "${20}" = "$tick" ] || return 2
                tr '\\000' '\\n' < "/proc/$p/cmdline" | grep -F -x -- "karyoforge-ssh-$token" >/dev/null || return 2
            }
            group_gone() { ! /bin/kill -0 -- "-$p" 2>/dev/null; }
            stop_group() {
                [ ! -L "$dir/pid" ] || { fail 'The SSH process receipt is linked; no signal was sent.'; return 125; }
                if [ ! -e "$dir/pid" ]; then
                    [ ! -e "$dir/started" ] || { fail 'The started SSH process has no identity receipt; its state is unknown.'; return 125; }
                    return 0
                fi
                identity
                own=$?
                if [ "$own" -eq 2 ]; then fail 'The remote process identity differs; no signal was sent.'; return 125; fi
                if [ "$own" -eq 1 ]; then group_gone; return $?; fi
                /bin/kill -TERM -- "-$p" 2>/dev/null || :
                n=0
                while [ "$n" -lt 10 ]; do
                    group_gone && return 0
                    sleep 0.1
                    n=$((n+1))
                done
                identity
                own=$?
                if [ "$own" -eq 0 ]; then /bin/kill -KILL -- "-$p" 2>/dev/null || :
                elif [ "$own" -eq 2 ]; then fail 'The remote process identity changed during cancellation.'; return 125
                fi
                n=0
                while ! group_gone && [ "$n" -lt 30 ]; do sleep 0.1; n=$((n+1)); done
                group_gone || fail 'The remote process group is still present; its state is unknown.'
            }
            """;

    static String start(String cwd, String id, String command) {
        String guardian = header(cwd, id) + """
                owner || exit 125
                ownpid=$$
                read -r stat < "/proc/$$/stat" || exit 125
                fields=${stat##*) }
                set -- $fields
                [ "$#" -ge 20 ] && [ "$3" = "$ownpid" ] && [ "$4" = "$ownpid" ] || exit 125
                tick=${20}
                boot=$(cat /proc/sys/kernel/random/boot_id) || exit 125
                printf '%s %s %s %s\\n' "$ownpid" "$tick" "$boot" "$token" > "$dir/pid.tmp" || exit 125
                mv -f -- "$dir/pid.tmp" "$dir/pid" || exit 125
                printf '%s\\n' "$token" > "$dir/started" || exit 125
                if [ -f "$dir/cancel" ]; then
                    printf '130\\n' > "$dir/result"
                    exit 130
                fi
                stopping=0
                trap 'stopping=1' HUP INT TERM
                self_stop() {
                    /bin/kill -TERM -- "-$ownpid" 2>/dev/null || :
                    sleep 1
                    /bin/kill -KILL -- "-$ownpid" 2>/dev/null || :
                    exit 130
                }
                """ + command + """
                 2>&3 </dev/null &
                payload=$!
                while [ -r "/proc/$payload/stat" ]; do
                    [ "$stopping" -eq 0 ] && [ ! -f "$dir/cancel" ] || self_stop
                    read -r child < "/proc/$payload/stat" || break
                    child=${child##*) }
                    set -- $child
                    [ "$2" = "$ownpid" ] || break
                    case "$1" in Z|X) break;; esac
                    sleep 0.1
                done
                wait "$payload"
                code=$?
                printf '%s\\n' "$code" > "$dir/result.tmp" || exit 125
                mv -f -- "$dir/result.tmp" "$dir/result" || exit 125
                while :; do
                    [ "$stopping" -eq 0 ] && [ ! -f "$dir/cancel" ] || self_stop
                    sleep 0.1
                done
                """;
        return CHANNELS + header(cwd, id) + """
                prepare || exit 125
                (set -C; : > "$dir/launch") 2>/dev/null || exit 125
                [ ! -e "$dir/result" ] && [ ! -e "$dir/pid" ] && [ ! -e "$dir/exit" ] && [ ! -e "$dir/started" ] || exit 125
                if [ -f "$dir/cancel" ]; then printf '130\\n' > "$dir/exit"; exit 130; fi
                command -v setsid >/dev/null 2>&1 || { fail 'Managed SSH execution requires setsid.'; exit 125; }
                launcher=''
                finish() {
                    trap - EXIT HUP INT TERM
                    : > "$dir/cancel"
                    if stop_group && [ -n "$launcher" ]; then wait "$launcher" 2>/dev/null || :; fi
                }
                trap finish EXIT
                trap 'exit 130' HUP INT TERM
                """ + "printf '%s\\n' " + RemoteShellArguments.quote(guardian) +
                " | setsid --wait /bin/sh -s -- \"karyoforge-ssh-$token\" &\n" + """
                launcher=$!
                while [ ! -s "$dir/result" ]; do
                    if [ ! -r "/proc/$launcher/stat" ]; then break; fi
                    read -r state < "/proc/$launcher/stat" || break
                    state=${state##*) }
                    case "$state" in Z\\ *|X\\ *) break;; esac
                    sleep 0.1
                done
                code=125
                if [ -s "$dir/result" ] && [ ! -L "$dir/result" ]; then
                    read -r code extra < "$dir/result" || code=125
                    case "$code" in ''|*[!0-9]*) code=125;; esac
                    [ "$code" -le 255 ] && [ -z "$extra" ] || code=125
                elif [ -f "$dir/cancel" ]; then code=130
                fi
                if ! stop_group; then exit 125; fi
                wait "$launcher" 2>/dev/null || :
                launcher=''
                trap - EXIT HUP INT TERM
                printf '%s\\n' "$code" > "$dir/exit.tmp" || exit 125
                mv -f -- "$dir/exit.tmp" "$dir/exit" || exit 125
                exit "$code"
                """;
    }

    static String cancel(String cwd, String id) {
        return CHANNELS + header(cwd, id) + """
                prepare || exit 125
                if ! terminal; then
                    : > "$dir/cancel" || exit 125
                    stop_group || exit 125
                fi
                printf 'KARYOFORGE_CANCELLED %s\\n' "$token"
                """;
    }

    static String status(String cwd, String id) {
        return CHANNELS + header(cwd, id) + """
                owner && terminal || exit 125
                printf 'KARYOFORGE_EXIT %s %s\\n' "$token" "$code"
                """;
    }
}
