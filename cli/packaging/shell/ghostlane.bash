# bash completion for ghostlane. Made from the program's own commands by cli/src/shell_files.rs.
_ghostlane() {
    local IFS=$' \t\n'
    local cur=${COMP_WORDS[COMP_CWORD]} prev=${COMP_WORDS[COMP_CWORD - 1]} words=
    COMPREPLY=()
    if [ "$COMP_CWORD" -eq 1 ]; then
        COMPREPLY=($(compgen -W "add list connect status disconnect refresh remove version run help --help --version" -- "$cur"))
        return
    fi
    case "${COMP_WORDS[1]} $prev" in
        'add --socket' | 'list --socket' | 'connect --socket' | 'status --socket' | 'disconnect --socket' | 'refresh --socket' | 'remove --socket' | 'run --socket' | 'run --subscription-file')
            compopt -o filenames 2>/dev/null; IFS=$'\n'; COMPREPLY=($(compgen -f -- "$cur")); return ;;
        'list --subscription' | 'connect --subscription' | 'run --subscription' | 'run --connect' | 'run --probe-url')
            return ;;
        'run --state-dir')
            compopt -o filenames 2>/dev/null; IFS=$'\n'; COMPREPLY=($(compgen -d -- "$cur")); return ;;
        'run --mode')
            COMPREPLY=($(compgen -W "tun proxy" -- "$cur")); return ;;
    esac
    case "${COMP_WORDS[1]}" in
        add) words='--socket --json' ;;
        list) words='--json --subscription --socket' ;;
        connect) words='--proxy --tun --kill-switch --subscription --socket --json' ;;
        status) words='--json --socket' ;;
        disconnect) words='--socket --json' ;;
        refresh) words='--socket --json' ;;
        remove) words='--socket --json' ;;
        version) words='--json' ;;
        run) words='--state-dir --socket --subscription --subscription-file --connect --mode --kill-switch --probe-url' ;;
        help) words='add list connect status disconnect refresh remove version run' ;;
    esac
    COMPREPLY=($(compgen -W "$words" -- "$cur"))
}
complete -F _ghostlane ghostlane
