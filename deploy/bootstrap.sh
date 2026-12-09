#!/usr/bin/env bash
# Prepares a fresh Ubuntu host to run the Reprise stack. Idempotent: safe to re-run.
#
# Run it as:  ssh -i <DEPLOY_KEY> <SSH_USER>@<SSH_HOST> 'sudo bash -s' < deploy/bootstrap.sh
set -euo pipefail

log() { printf '\n== %s\n' "$1"; }

log "swapfile"
# A small cloud VM (about 1 GB of RAM) ships with no swap. Swap is not here to be used in steady
# state -- the stack fits in RAM -- but so that a spike degrades instead of being killed.
if ! swapon --show | grep -q '/swapfile'; then
  fallocate -l 4G /swapfile
  chmod 600 /swapfile
  mkswap /swapfile
  swapon /swapfile
  grep -q '^/swapfile' /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
  echo "created"
else
  echo "already present"
fi

log "swappiness"
# Default 60 is aggressive for a JVM: GC touches the whole heap, so paging heap out is
# pathological rather than merely slow. 10 makes the kernel prefer dropping page cache.
printf 'vm.swappiness=10\n' > /etc/sysctl.d/99-reprise.conf
sysctl -q -w vm.swappiness=10
sysctl -n vm.swappiness

log "security updates"
# The trim below turns the unattended-upgrades *service* off, and that is not what installs
# updates: the service is a resident process whose job is to finish an upgrade at shutdown. The
# installing is done by a oneshot that apt-daily-upgrade.timer starts once a day, and only while
# APT::Periodic::Unattended-Upgrade is "1"; apt-daily.timer refreshes the package lists it reads.
# Both are stated here rather than left to whatever the image shipped: a host that came with them
# off would go unpatched without a word, and it faces the internet and listens for SSH.
#
# Before the trim, so that a package installed here has its service turned off by it. Nothing
# reboots the host: a new kernel waits for the operator (docs/reprise-cicd.md, "Host patching
# and reboots"), and Docker's own packages are outside the origin this installs from.
if ! command -v unattended-upgrade >/dev/null 2>&1; then
  apt-get update -qq
  apt-get install -y -qq unattended-upgrades
fi
printf 'APT::Periodic::Update-Package-Lists "1";\nAPT::Periodic::Unattended-Upgrade "1";\n' \
  > /etc/apt/apt.conf.d/20auto-upgrades
systemctl enable --now apt-daily.timer apt-daily-upgrade.timer >/dev/null
systemctl is-enabled apt-daily.timer apt-daily-upgrade.timer

log "trim unused daemons"
# ~154 MB measured. None of these do anything useful on a single-disk cloud VM with no
# desktop and no snaps -- fwupd included: a firmware updater has nothing to update on a
# virtual machine. Oracle Cloud Agent (oci-wlp, gomon, agent) is deliberately LEFT
# RUNNING: losing console access to a host whose firewall is managed from that console is
# a poor trade for its ~110 MB.
# packagekit is a static, D-Bus-activatable unit: apt-get can transiently re-trigger it
# mid-run, so it may read `active` immediately after a run and settles on the next
# guarded pass.
for svc in snapd multipathd unattended-upgrades packagekit fwupd; do
  if systemctl is-enabled "$svc" >/dev/null 2>&1 || systemctl is-active "$svc" >/dev/null 2>&1; then
    systemctl disable --now "$svc" >/dev/null 2>&1 || true
    echo "disabled $svc"
  else
    echo "$svc already off"
  fi
done

log "journal cap"
# Unbounded journals reached 2.0 GB on the sibling host. Disk is not scarce here, but an
# unbounded log is a slow leak with no owner.
mkdir -p /etc/systemd/journald.conf.d
printf '[Journal]\nSystemMaxUse=200M\n' > /etc/systemd/journald.conf.d/99-reprise.conf
systemctl restart systemd-journald
journalctl --disk-usage

log "firewall"
# 80 and 443 were opened by hand before this script existed, and the rules are already
# persisted. Inserting them again would stack duplicates above the REJECT, so each is
# added only when absent. -C returns non-zero when the rule is not present.
for port in 80 443; do
  if iptables -C INPUT -p tcp -m state --state NEW --dport "$port" -j ACCEPT 2>/dev/null; then
    echo "port $port already allowed"
  else
    reject_line=$(iptables -L INPUT --line-numbers -n | awk '/REJECT/ {print $1; exit}')
    iptables -I INPUT "${reject_line:-1}" -p tcp -m state --state NEW --dport "$port" -j ACCEPT
    echo "port $port allowed"
  fi
done
netfilter-persistent save >/dev/null
iptables -L INPUT -n --line-numbers | head -10

log "docker"
if ! command -v docker >/dev/null 2>&1; then
  install -m 0755 -d /etc/apt/keyrings
  curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc
  chmod a+r /etc/apt/keyrings/docker.asc
  echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/ubuntu $(. /etc/os-release && echo "$VERSION_CODENAME") stable" \
    > /etc/apt/sources.list.d/docker.list
  apt-get update -qq
  apt-get install -y -qq docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
  usermod -aG docker ubuntu
  echo "installed"
else
  echo "already installed"
fi
docker --version
docker compose version

log "deploy directory"
install -d -o ubuntu -g ubuntu -m 0755 /opt/reprise
ls -ld /opt/reprise

log "gh logout"
# The gh login on this host carries repo scope -- read and write to every private
# repository the account owns -- on a machine whose only job is to run one image. It
# cannot pull packages anyway, for want of read:packages.
sudo -u ubuntu gh auth logout --hostname github.com 2>/dev/null && echo "logged out" || echo "no gh login"

log "done"
free -m
