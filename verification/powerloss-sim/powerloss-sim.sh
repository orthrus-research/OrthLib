#!/usr/bin/env bash
# The region storage power-loss simulation (docs/storage-powerloss-sim.md). Opt-in, never part of the build or CI.
#
# It records every write and flush of a storage workload with dm-log-writes, replays the log onto copies of the
# device at every flush, FUA write and mark and at sampled points between them, mounts each copy, and runs the
# verifier on it in a fresh JVM.
#
# Root: sudo (non-interactive) runs losetup, dmsetup, mount and umount, and nothing else. Every device it names is
# checked first: a loop device must be one this run attached, over an image file in this run's folder; the dm device
# must be this run's own. mkfs runs on the image file itself, and the replay writes image files, both as the user.
# A trap tears everything down on any exit and writes what is left to teardown.txt; the state file keeps a line for
# anything it could not remove, for `teardown RUN_DIR`. INT, TERM and HUP stop the JVM the run waits for, then exit.
#
# Usage:
#   powerloss-sim.sh run --scratch DIR --fs ext4|btrfs --replay-log EXE [--codecs FRESH,REOPEN] [--rounds N]
#                        [--corpus GROUP --dicts DIR] [--samples N] [--subsets N] [--seed N] [--size-mib N]
#                        [--label NAME] [--keep] [--fault FAULT] [--scenario plain|aborts]
#   --scenario aborts covers the aborted side: rounds whose first force fails abort and write their range notes, the
#   group compacts as early as it can, and the fresh and resume runs halt with one root of their last round written,
#   so that the next open decides it aborted. plain (the default) halts with every root written.
#   --fault makes a control run: the workload leaves out a durability step (no-force, no-dir-sync) or plants an
#   engine bug (free-before-durable, decide-per-file, decide-from-cache, skip-range, drop-range-from-cache; all but
#   the first also in the verifier's opens), and the run should then report violations.
#   powerloss-sim.sh teardown RUN_DIR      remove what an interrupted run left behind (its trap normally does)
#
# Check that no Workbench timing session or lab simulation is running before a run: this is I/O heavy.
set -euo pipefail

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
PLOG="$HERE/plog.py"

die() { echo "powerloss-sim: $*" >&2; exit 1; }
log() { echo "[$(date +%H:%M:%S)] $*"; }

RUN=""
STATE=""
CHILD=""

# The run folder's path may hold only these characters, so that the state file splits into fields cleanly.
SAFE_PATH='^/[A-Za-z0-9/._-]+$'

# ---------------------------------------------------------------- the state file
# One line for each object this run made: "loop DEVICE IMAGE", "dm NAME" or "mount FOLDER". A line is added once its
# object exists and removed only once the object is gone, so a teardown that fails leaves the line for the next one.

state_add() { printf '%s\n' "$*" >> "$STATE"; }

state_has() { # kind name
    awk -v k="$1" -v n="$2" '$1 == k && $2 == n { found = 1 } END { exit !found }' "$STATE"
}

state_drop() { # kind name
    awk -v k="$1" -v n="$2" '!($1 == k && $2 == n)' "$STATE" > "$STATE.new"
    mv -- "$STATE.new" "$STATE"
}

# ---------------------------------------------------------------- guarded root actions

under_run() { # path must be inside this run's folder
    local p
    p=$(realpath -m -- "$1")
    [[ -n "$RUN" && "$p" == "$RUN"/* ]] || die "refusing $1: not inside the run folder $RUN"
}

backed_by() { # loop-device image: whether the device is attached, over that image
    local back
    back=$(sudo -n losetup -nO BACK-FILE -- "$1" 2> /dev/null) || return 1
    [[ -n "$back" && "$(realpath -m -- "${back% (deleted)}")" == "$2" ]]
}

attach() { # image file -> loop device it is attached to
    local img dev
    img=$(realpath -- "$1")
    under_run "$img"
    [[ -f "$img" ]] || die "refusing to attach $img: not a regular file"
    dev=$(sudo -n losetup --find --show -- "$img") || die "losetup could not attach $img"
    if [[ ! "$dev" =~ ^/dev/loop[0-9]+$ ]]; then
        # Record whatever loop device holds the image now, so that the teardown detaches it.
        local d
        for d in $(sudo -n losetup -nO NAME -j "$img"); do
            [[ "$d" =~ ^/dev/loop[0-9]+$ ]] && backed_by "$d" "$img" && state_add "loop $d $img"
        done
        die "losetup printed '$dev' for $img"
    fi
    state_add "loop $dev $img"
    backed_by "$dev" "$img" || die "$dev is not backed by $img"
    echo "$dev"
}

our_loop() { # a loop device this run attached, still over its image
    local dev=$1 img
    [[ "$dev" =~ ^/dev/loop[0-9]+$ ]] || die "refusing $dev: not a loop device"
    img=$(awk -v d="$dev" '$1 == "loop" && $2 == d { print $3 }' "$STATE" | tail -n 1)
    [[ -n "$img" ]] || die "refusing $dev: this run did not attach it"
    under_run "$img"
    backed_by "$dev" "$img" || die "refusing $dev: not backed by $img"
}

detach() {
    local img i
    our_loop "$1"
    img=$(awk -v d="$1" '$1 == "loop" && $2 == d { print $3 }' "$STATE" | tail -n 1)
    sudo -n losetup -d -- "$1" || { echo "powerloss-sim: losetup -d $1 failed" >&2; return 1; }
    # On a device still in use, losetup -d only marks it to detach when the last user lets go: wait a little for that.
    for i in 1 2 3 4 5 6 7 8 9 10; do
        if ! backed_by "$1" "$img"; then state_drop loop "$1"; return 0; fi
        sleep 0.2
    done
    echo "powerloss-sim: $1 is still attached (in use)" >&2
    return 1
}

our_dm() {
    [[ "$1" =~ ^orthlib-plsim-[0-9a-z]+$ ]] || die "refusing dm device $1: not this harness's name"
    state_has dm "$1" || die "refusing dm device $1: this run did not create it"
}

dm_create() { # name data-loop log-loop sectors
    [[ "$1" =~ ^orthlib-plsim-[0-9a-z]+$ ]] || die "bad dm name $1"
    our_loop "$2"
    our_loop "$3"
    [[ "$4" =~ ^[0-9]+$ ]] || die "bad size $4"
    ! sudo -n dmsetup info -- "$1" > /dev/null 2>&1 || die "a dm device named $1 exists already"
    echo "$1" > "$RUN/dm-name"
    sudo -n dmsetup create "$1" --table "0 $4 log-writes $2 $3" || die "dmsetup create $1 failed"
    state_add "dm $1"
}

dm_remove() {
    our_dm "$1"
    sudo -n dmsetup remove -- "$1" || { echo "powerloss-sim: dmsetup remove $1 failed" >&2; return 1; }
    state_drop dm "$1"
}

mount_dev() { # device mount-point [mount options]
    local dev=$1 mnt
    mnt=$(realpath -- "$2")
    under_run "$mnt"
    if [[ "$dev" == /dev/mapper/* ]]; then our_dm "${dev#/dev/mapper/}"; else our_loop "$dev"; fi
    # Recorded first: a mount that fails after mounting is still unmounted by the teardown.
    state_add "mount $mnt"
    if ! sudo -n mount ${3:+-o "$3"} -- "$dev" "$mnt"; then
        findmnt -rn --mountpoint "$mnt" > /dev/null || state_drop mount "$mnt"
        return 1
    fi
}

umount_dir() {
    local mnt
    mnt=$(realpath -- "$1")
    under_run "$mnt"
    state_has mount "$mnt" || die "refusing to unmount $mnt: this run did not mount it"
    sudo -n umount -- "$mnt" || { echo "powerloss-sim: umount $mnt failed" >&2; return 1; }
    state_drop mount "$mnt"
}

# ---------------------------------------------------------------- children and signals

run_child() { # command...: runs it in the background and waits, so that a signal reaches its trap at once
    local rc=0
    "$@" &
    CHILD=$!
    wait "$CHILD" || rc=$?
    CHILD=""
    return "$rc"
}

stop_child() { # stops a running child (TERM, then KILL after 10 s) and waits for it
    [[ -n "$CHILD" ]] || return 0
    local killer
    kill -TERM "$CHILD" 2> /dev/null || true
    ( sleep 10; kill -KILL "$CHILD" ) > /dev/null 2>&1 &
    killer=$!
    wait "$CHILD" 2> /dev/null || true
    kill -KILL "$killer" 2> /dev/null || true  # KILL: the killer inherits the ignored TERM
    wait "$killer" 2> /dev/null || true
    CHILD=""
}

# The handlers write to the script's own output (8 and 9), not to whatever a child's output went to when it came.
on_signal() { # exit status
    trap '' INT TERM HUP
    echo "powerloss-sim: stopped by a signal" >&9
    stop_child
    exit "$1"
}

on_exit() {
    local status=$?
    trap '' INT TERM HUP
    stop_child
    if ! teardown >&8 2>&9 && [[ $status == 0 ]]; then status=3; fi
    exit "$status"
}

install_traps() {
    exec 8>&1 9>&2
    trap 'on_signal 130' INT
    trap 'on_signal 143' TERM
    trap 'on_signal 129' HUP
    trap on_exit EXIT
}

# ---------------------------------------------------------------- teardown

teardown() { # removes what the state file lists; returns 1 when anything is left
    [[ -n "$STATE" && -f "$STATE" ]] || return 0
    set +e
    local kind a b
    # Each action runs in a subshell, so that a guard's refusal stops that action and not the teardown.
    while read -r kind a _; do
        [[ "$kind" == mount ]] || continue
        if ! findmnt -rn --mountpoint "$a" > /dev/null; then
            state_drop mount "$a"
        elif ! ( umount_dir "$a" ); then
            sleep 1
            ( umount_dir "$a" )
        fi
    done < <(tac "$STATE")
    while read -r kind a _; do
        [[ "$kind" == dm ]] || continue
        if sudo -n dmsetup info -- "$a" > /dev/null 2>&1; then ( dm_remove "$a" ); else state_drop dm "$a"; fi
    done < <(tac "$STATE")
    while read -r kind a b; do
        [[ "$kind" == loop ]] || continue
        if backed_by "$a" "$b"; then ( detach "$a" ); else state_drop loop "$a"; fi
    done < <(tac "$STATE")
    local leak=0 name=""
    [[ -f "$RUN/dm-name" ]] && name=$(cat "$RUN/dm-name")
    {
        echo "# teardown check $(date -u +%Y-%m-%dT%H:%M:%SZ)"
        echo "## losetup -a"; sudo -n losetup -a
        echo "## dmsetup ls"; sudo -n dmsetup ls
        echo "## mounts under the run folder"; findmnt -rn -o TARGET,SOURCE | grep -F -- "$RUN" || echo "(none)"
        echo "## left in the state file"; cat "$STATE"; [[ -s "$STATE" ]] || echo "(nothing)"
        sudo -n losetup -a | grep -qF -- "$RUN" && leak=1
        [[ -n "$name" ]] && sudo -n dmsetup ls | awk '{ print $1 }' | grep -qxF -- "$name" && leak=1
        findmnt -rn -o TARGET | grep -qF -- "$RUN" && leak=1
        [[ -s "$STATE" ]] && leak=1
        if [[ $leak == 0 ]]; then echo "CLEAN"; else echo "LEFT BEHIND"; fi
    } > "$RUN/teardown.txt" 2>&1
    tail -n 1 "$RUN/teardown.txt"
    [[ "$(tail -n 1 "$RUN/teardown.txt")" == CLEAN ]]
}

# ---------------------------------------------------------------- the run

check_point() { # id kind entry before phase image
    local id=$1 kind=$2 entry=$3 before=$4 phase=$5 img=$6 dev rc=0 result
    cp --reflink=auto -- "$img" "$RUN/check.img"
    dev=$(attach "$RUN/check.img")
    if mount_dev "$dev" "$RUN/check-mnt" nosuid,nodev,noexec 2> "$RUN/mount.err"; then
        run_child "$JAVA" -cp "$CP" dev.orthlib.storage.powerloss.PowerLossVerifier --group "$RUN/check-mnt/group" \
            --sidecar "$RUN/sidecar.tsv" --phase "$phase" --fault "${FAULT:-none}" "${DICT_ARGS[@]}" "${SCENARIO_ARGS[@]}" \
            > "$RUN/verify.out" 2>&1 \
            < /dev/null || rc=$?
        # A verifier stopped by a signal (killed, or exiting for an interrupt) gives no result: stop the run.
        (( rc < 128 )) || die "the verifier at point $id stopped with status $rc; the run is stopped, not this point failed"
        umount_dir "$RUN/check-mnt"
        result=$(grep '^RESULT' "$RUN/verify.out" | tail -n 1 || true)
        [[ -n "$result" ]] || result="RESULT error (no result line)"
    else
        rc=10
        result="RESULT mount-failed $(tr '\n' ' ' < "$RUN/mount.err")"
    fi
    detach "$dev"
    printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\n' "$id" "$kind" "$entry" "$before" "$phase" "$rc" "$result" >> "$RUN/results.tsv"
    if [[ $rc != 0 ]]; then
        mkdir -p "$RUN/failures"
        cp -- "$RUN/verify.out" "$RUN/failures/point-$id.txt" 2> /dev/null || true
        cp -- "$RUN/mount.err" "$RUN/failures/point-$id.mount.err" 2> /dev/null || true
        mv -- "$RUN/check.img" "$RUN/failures/point-$id.img"
        log "point $id ($kind $entry $before, $phase): $result"
    else
        rm -f -- "$RUN/check.img"
    fi
}

run_workload() { # run codec stop
    log "workload: $1 run, $2, stop $3"
    run_child "$JAVA" -cp "$CP" dev.orthlib.storage.powerloss.PowerLossWorkload --group "$RUN/mnt/group" \
        --sidecar "$RUN/sidecar.tsv" --run "$1" --codec "$2" --stop "$3" --rounds "$ROUNDS" --seed "$SEED" \
        --mark-command "$RUN/mark.sh" --fault "$FAULT" "${CORPUS_ARGS[@]}" "${DICT_ARGS[@]}" "${SCENARIO_ARGS[@]}" \
        < /dev/null > "$RUN/workload-$1.out" 2>&1 \
        || { cat "$RUN/workload-$1.out" >&2; die "the $1 run failed"; }
}

cmd_run() {
    local scratch="" fs="" replay="" codecs="deflate,zstd" corpus="" dicts="" samples=20 subsets=20 size=512 label=""
    local keep=0 scenario=plain
    FAULT=none
    ROUNDS=10
    SEED=1
    while [[ $# -gt 0 ]]; do
        case "$1" in
            --scratch) scratch=$2; shift 2 ;;
            --fs) fs=$2; shift 2 ;;
            --replay-log) replay=$2; shift 2 ;;
            --codecs) codecs=$2; shift 2 ;;
            --rounds) ROUNDS=$2; shift 2 ;;
            --corpus) corpus=$2; shift 2 ;;
            --dicts) dicts=$2; shift 2 ;;
            --samples) samples=$2; shift 2 ;;
            --subsets) subsets=$2; shift 2 ;;
            --seed) SEED=$2; shift 2 ;;
            --size-mib) size=$2; shift 2 ;;
            --label) label=$2; shift 2 ;;
            --keep) keep=1; shift ;;
            --fault) FAULT=$2; shift 2 ;;
            --scenario) scenario=$2; shift 2 ;;
            *) die "unknown option $1" ;;
        esac
    done
    [[ -n "$scratch" && -d "$scratch" ]] || die "--scratch must be an existing folder"
    [[ "$(realpath -- "$scratch")" =~ $SAFE_PATH ]] \
        || die "refusing --scratch $scratch: its path may hold only letters, digits and / . _ -"
    [[ "$fs" == ext4 || "$fs" == btrfs ]] || die "--fs is ext4 or btrfs"
    [[ -x "$replay" ]] || die "--replay-log must be the replay-log executable (xfstests src/log-writes)"
    [[ "$codecs" =~ ^(deflate|zstd),(deflate|zstd)$ ]] || die "--codecs is FRESH,REOPEN of deflate and zstd"
    [[ "$size" =~ ^[0-9]+$ && $size -ge 256 && $size -le 1024 ]] || die "--size-mib is 256 to 1024"
    [[ -z "$label" || "$label" =~ ^[a-z0-9-]+$ ]] || die "--label is [a-z0-9-]"
    [[ "$scenario" == plain || "$scenario" == aborts ]] || die "--scenario is plain or aborts"
    SCENARIO_ARGS=()
    HALT=halt
    if [[ "$scenario" == aborts ]]; then SCENARIO_ARGS=(--aborts); HALT=halt-mid; fi
    CORPUS_ARGS=()
    DICT_ARGS=()
    [[ -n "$corpus" ]] && CORPUS_ARGS=(--corpus "$(realpath -- "$corpus")")
    [[ -n "$dicts" ]] && DICT_ARGS=(--dicts "$(realpath -- "$dicts")")
    sudo -n true || die "needs non-interactive sudo for losetup, dmsetup, mount and umount"

    RUN=$(realpath -- "$scratch")/run-$fs${label:+-$label}-$(date +%Y%m%d-%H%M%S)
    mkdir -- "$RUN"
    STATE="$RUN/state"
    : > "$STATE"
    install_traps
    mkdir -- "$RUN/mnt" "$RUN/check-mnt" "$RUN/rootdir"
    log "run folder $RUN"
    { echo "head=$(git -C "$REPO" rev-parse HEAD)"; echo "## git status --porcelain"; git -C "$REPO" status --porcelain; } \
        > "$RUN/source.txt"

    (cd "$REPO" && ./gradlew -q :storage:powerLossSimClasspath --console=plain)
    JAVA=$(cat "$REPO/storage/build/powerloss-sim/java.txt")
    CP=$(cat "$REPO/storage/build/powerloss-sim/classpath.txt")

    # The device: an image file, made a file system as the user. The base is its state before the log starts.
    truncate -s "${size}M" "$RUN/data.img"
    truncate -s 1G "$RUN/log.img"
    case "$fs" in
        ext4) mkfs.ext4 -q -F -E "nodiscard,root_owner=$(id -u):$(id -g)" "$RUN/data.img" ;;
        btrfs) mkfs.btrfs -q -K --rootdir "$RUN/rootdir" "$RUN/data.img" ;;
    esac
    cp --reflink=auto -- "$RUN/data.img" "$RUN/base.img"

    # The stack: loop devices over the data and log images, dm-log-writes over them, the file system on top.
    local data_dev log_dev name sectors
    data_dev=$(attach "$RUN/data.img")
    log_dev=$(attach "$RUN/log.img")
    name="orthlib-plsim-$(head -c 4 /dev/urandom | od -An -tx1 | tr -d ' \n')"
    sectors=$(( $(stat -c %s "$RUN/data.img") / 512 ))
    dm_create "$name" "$data_dev" "$log_dev" "$sectors"
    printf '#!/usr/bin/env bash\nset -euo pipefail\n[[ "$1" =~ ^[a-z0-9-]{1,64}$ ]] || { echo "bad mark $1" >&2; exit 2; }\nexec sudo -n dmsetup message %q 0 mark "$1"\n' \
        "$name" > "$RUN/mark.sh"
    chmod 700 "$RUN/mark.sh"
    "$RUN/mark.sh" mkfs-done
    mount_dev "/dev/mapper/$name" "$RUN/mnt"
    findmnt -rn -o FSTYPE,OPTIONS --mountpoint "$RUN/mnt" | tee "$RUN/mount-options.txt"
    [[ -O "$RUN/mnt" ]] || die "the file system's root is not the user's"

    # Two unclean stops: the fresh run halts in its last round, and the resume run, on the same mount, decides that
    # round from the page cache (format 6.4.6) and halts in its own last round.
    run_workload fresh "${codecs%,*}" "$HALT"
    run_workload resume "${codecs%,*}" "$HALT"
    # Unmount before the last run, so that the reopen run reads the group from the device, not the page cache, and
    # decides the resume run's last round from there.
    umount_dir "$RUN/mnt"
    mount_dev "/dev/mapper/$name" "$RUN/mnt"
    run_workload reopen "${codecs#*,}" close
    umount_dir "$RUN/mnt"
    dm_remove "$name"
    detach "$log_dev"
    detach "$data_dev"

    # The log, the plan, and a check that the log replays to the device as it ended.
    python3 "$PLOG" stats "$RUN/log.img" | tee "$RUN/log-stats.txt"
    python3 "$PLOG" list "$RUN/log.img" > "$RUN/entries.tsv"
    python3 "$PLOG" plan "$RUN/log.img" --samples "$samples" --subsets "$subsets" --seed "$SEED" > "$RUN/points.tsv"
    # Both replays of the whole log, replay-log's and plog.py's own, must give the device as it ended. A log that stopped
    # short (a full log device) or writes that went around the log target would not.
    local last
    last=$(( $(wc -l < "$RUN/entries.tsv") - 1 ))
    cp --reflink=auto -- "$RUN/base.img" "$RUN/full.img"
    run_child "$replay" --log "$RUN/log.img" --replay "$RUN/full.img"
    if cmp -s "$RUN/full.img" "$RUN/data.img"; then echo "full replay equals the device: yes" | tee "$RUN/replay-check.txt"
    else echo "full replay equals the device: NO" | tee "$RUN/replay-check.txt"; fi
    cp --reflink=auto -- "$RUN/base.img" "$RUN/full.img"
    run_child python3 "$PLOG" replay "$RUN/log.img" "$RUN/full.img" --through "$last"
    if cmp -s "$RUN/full.img" "$RUN/data.img"; then echo "plog.py replay equals the device: yes" | tee -a "$RUN/replay-check.txt"
    else echo "plog.py replay equals the device: NO" | tee -a "$RUN/replay-check.txt"; fi
    rm -f -- "$RUN/full.img"
    ! grep -q ': NO$' "$RUN/replay-check.txt" || die "the log does not replay to the device as it ended (replay-check.txt)"
    log "$(wc -l < "$RUN/points.tsv") replay points"

    # Forward through the log once: each prefix point extends the replay, each subset point works on a copy.
    : > "$RUN/results.tsv"
    cp --reflink=auto -- "$RUN/base.img" "$RUN/cur.img"
    local pos=-1 id kind entry before seed phase n=0
    while IFS=$'\t' read -r -u 3 id kind entry before seed phase; do
        if [[ "$kind" == prefix ]]; then
            if (( entry > pos )); then
                run_child "$replay" --log "$RUN/log.img" --replay "$RUN/cur.img" --start-entry $((pos + 1)) \
                    --limit $((entry - pos))
                pos=$entry
            fi
            check_point "$id" prefix "$entry" - "$phase" "$RUN/cur.img"
        else
            (( entry == pos )) || die "plan order: subset point $id after entry $entry, replay at $pos"
            cp --reflink=auto -- "$RUN/cur.img" "$RUN/subset.img"
            python3 "$PLOG" subset "$RUN/log.img" "$RUN/subset.img" --after "$entry" --before "$before" --seed "$seed" \
                >> "$RUN/subsets.txt"
            check_point "$id" subset "$entry" "$before" "$phase" "$RUN/subset.img"
            rm -f -- "$RUN/subset.img"
        fi
        n=$((n + 1))
        (( n % 50 == 0 )) && log "$n points checked"
    done 3< "$RUN/points.tsv"

    # The replay the points were checked on, step by step, must also end at the device as it ended: the last point is
    # the last entry.
    local forward=yes
    (( pos == last )) && cmp -s "$RUN/cur.img" "$RUN/data.img" || forward=NO
    echo "incremental replay (to entry $pos of $last) equals the device: $forward" | tee -a "$RUN/replay-check.txt"

    local pass fail
    pass=$(awk -F'\t' '$6 == 0' "$RUN/results.tsv" | wc -l)
    fail=$(awk -F'\t' '$6 != 0' "$RUN/results.tsv" | wc -l)
    {
        echo "fs=$fs size_mib=$size codecs=$codecs rounds=$ROUNDS seed=$SEED samples=$samples subsets=$subsets fault=$FAULT scenario=$scenario"
        echo "decided: $(grep -E '^decided' "$RUN/sidecar.tsv" | tr '\t\n' ' ;')"
        echo "aborted in a run: $(grep -cE '^commit.*aborted' "$RUN/sidecar.tsv" || true)"
        echo "source: $(head -n 1 "$RUN/source.txt") dirty_paths=$(tail -n +3 "$RUN/source.txt" | wc -l)"
        echo "mount: $(cat "$RUN/mount-options.txt")"
        cat "$RUN/log-stats.txt" "$RUN/replay-check.txt"
        echo "points: $(wc -l < "$RUN/points.tsv") (prefix $(awk -F'\t' '$2 == "prefix"' "$RUN/points.tsv" | wc -l)," \
            "subset $(awk -F'\t' '$2 == "subset"' "$RUN/points.tsv" | wc -l))"
        echo "pass=$pass fail=$fail"
    } | tee "$RUN/summary.txt"
    if [[ $keep == 0 ]]; then rm -f -- "$RUN/cur.img" "$RUN/base.img"; fi
    [[ $forward == yes ]] || die "the incremental replay does not end at the device as it ended"
}

main() {
    case "${1:-}" in
        run) shift; cmd_run "$@" ;;
        teardown)
            [[ $# -eq 2 && -f "$2/state" ]] || die "usage: teardown RUN_DIR (a run folder with a state file)"
            RUN=$(realpath -- "$2")
            [[ "$RUN" =~ $SAFE_PATH ]] || die "refusing $RUN: its path may hold only letters, digits and / . _ -"
            STATE="$RUN/state"
            trap '' INT TERM HUP
            teardown ;;
        *) awk 'NR > 1 && /^set -euo/ { exit } NR > 1' "$0"; exit 2 ;;
    esac
}

# Sourced (by the tests), it only defines its functions.
if [[ "${BASH_SOURCE[0]}" == "$0" ]]; then main "$@"; fi
