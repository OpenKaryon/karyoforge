#!/bin/bash
set -euo pipefail
umask 077
owner=${KARYOFORGE_FIXTURE_OWNER:?}
[[ "$owner" =~ ^[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}$ ]]
test -s /run/karyoforge-remote/client.pub

root="/work/karyoforge-fixture-$owner"
mkdir -p /run/sshd /run/munge /var/spool/slurmctld /var/spool/slurmd \
    /var/log/slurm /home/fixture/.ssh "$root"
install -o fixture -g fixture -m 0600 /run/karyoforge-remote/client.pub /home/fixture/.ssh/authorized_keys
chown fixture:fixture /home/fixture/.ssh "$root"
chmod 0700 /home/fixture/.ssh "$root"
printf '%s' "$owner" > "$root/owner"
chown fixture:fixture "$root/owner"
chown munge:munge /run/munge /var/log/munge /var/lib/munge
chmod 0755 /run/munge
if [ ! -s /etc/munge/munge.key ]; then
    dd if=/dev/urandom of=/etc/munge/munge.key bs=1024 count=1 status=none
fi
chown munge:munge /etc/munge/munge.key
chmod 0400 /etc/munge/munge.key
chown slurm:slurm /var/spool/slurmctld /var/log/slurm
chmod 0755 /var/spool/slurmctld /var/spool/slurmd /var/log/slurm
ssh-keygen -A

children=()
cleanup() {
    trap - EXIT TERM INT
    if [ "${#children[@]}" -gt 0 ]; then
        kill -TERM "${children[@]}" 2>/dev/null || true
        wait "${children[@]}" 2>/dev/null || true
    fi
}
trap cleanup EXIT
trap 'exit 0' TERM INT
runuser -u munge -- /usr/sbin/munged --foreground & children+=("$!")
for attempt in {1..100}; do
    [ ! -S /run/munge/munge.socket.2 ] || break
    sleep 0.1
done
test -S /run/munge/munge.socket.2
/usr/sbin/slurmctld -D & children+=("$!")
/usr/sbin/slurmd -D & children+=("$!")
/usr/sbin/sshd -D -e & children+=("$!")
for attempt in {1..150}; do
    if scontrol ping 2>/dev/null | grep -q 'is UP' &&
       sinfo -h -N -o '%T' 2>/dev/null | grep -q '^idle$'; then
        printf '%s\n' "$owner" > /run/karyoforge-remote-ready
        echo 'Owned KaryoForge SSH, Python/R and Slurm fixture is ready'
        wait -n "${children[@]}"
        exit 1
    fi
    sleep 0.2
done
echo 'The owned SSH/Slurm fixture did not become ready' >&2
exit 1
