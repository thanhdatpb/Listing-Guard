#!/usr/bin/env bash
# Chuẩn bị một VPS Ubuntu 24.04 trống để chạy Listing Guard bằng Docker Compose + Cloudflare Tunnel (docs/deploy-vps.md).
#
#   sudo bash scripts/vps/bootstrap.sh            # chạy lần đầu (hoặc chạy lại: mọi bước đều idempotent)
#
# Biến tuỳ chọn (đặt trước lệnh, ví dụ: sudo SWAP_SIZE=4G bash scripts/vps/bootstrap.sh):
#   DEPLOY_USER=deploy         tài khoản chạy ứng dụng (được sudo và vào nhóm docker)
#   SWAP_SIZE=2G               dung lượng /swapfile nếu máy chưa có swap file
#   TIMEZONE=Asia/Ho_Chi_Minh  múi giờ (cron backup 02:00 chạy theo múi giờ này)
#   SSH_HARDEN=ask             ask: hỏi xác nhận trước khi reload sshd | yes: không hỏi | no: bỏ qua bước SSH
#   ALLOW_ARM64=0              1 để chạy thử trên arm64 (CHƯA THỬ; xem deploy/oracle/bootstrap.sh cho Oracle A1)
#
# Đã chạy trên: Ubuntu 24.04 LTS amd64 (Linode, 4 vCPU / 8 GB), 2026-12. arm64 chưa thử bằng script này.
# Không mở cổng nào: ứng dụng ra ngoài qua Cloudflare Tunnel (kết nối đi ra); firewall của nhà cung cấp chỉ cần cổng 22.
set -euo pipefail

DEPLOY_USER=${DEPLOY_USER:-deploy}
SWAP_SIZE=${SWAP_SIZE:-2G}
TIMEZONE=${TIMEZONE:-Asia/Ho_Chi_Minh}
SSH_HARDEN=${SSH_HARDEN:-ask}
ALLOW_ARM64=${ALLOW_ARM64:-0}

step() { printf '\n==> %s\n' "$1"; }
warn() { printf '  CẢNH BÁO: %s\n' "$1" >&2; }
die()  { printf '\nLỖI: %s\n' "$1" >&2; exit 1; }

[[ ${EUID} -eq 0 ]] || die "Chạy bằng sudo: sudo bash $0"

# shellcheck source=/dev/null
. /etc/os-release
arch=$(dpkg --print-architecture)
[[ ${ID:-} == ubuntu && ${VERSION_ID:-} == 24.04 ]] || die "Script chỉ hỗ trợ Ubuntu 24.04 (máy này: ${PRETTY_NAME:-không rõ})."
case $arch in
  amd64) ;;
  arm64) [[ $ALLOW_ARM64 == 1 ]] || die "arm64 chưa thử với script này. Đặt ALLOW_ARM64=1 để chạy thử, hoặc dùng deploy/oracle/bootstrap.sh."
         warn "arm64: chưa thử, theo dõi kỹ từng bước." ;;
  *) die "Kiến trúc $arch không được hỗ trợ." ;;
esac

step "Cập nhật Ubuntu và cài gói cần thiết"
export DEBIAN_FRONTEND=noninteractive
apt-get update -q
apt-get upgrade -y -q
apt-get install -y -q ca-certificates curl gnupg git tmux unattended-upgrades fail2ban openssh-server

step "Múi giờ: $TIMEZONE"
if [[ $(timedatectl show -p Timezone --value) != "$TIMEZONE" ]]; then
  timedatectl set-timezone "$TIMEZONE"
fi
timedatectl show -p Timezone --value

step "Cài Docker Engine + Compose từ repo chính thức của Docker"
if [[ ! -s /etc/apt/keyrings/docker.asc ]]; then
  install -m 0755 -d /etc/apt/keyrings
  key_tmp=$(mktemp)
  curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o "$key_tmp"
  install -m 0644 "$key_tmp" /etc/apt/keyrings/docker.asc
  rm -f "$key_tmp"
fi
codename=${UBUNTU_CODENAME:-$VERSION_CODENAME}
docker_list="deb [arch=$arch signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/ubuntu $codename stable"
if [[ $(cat /etc/apt/sources.list.d/docker.list 2>/dev/null) != "$docker_list" ]]; then
  printf '%s\n' "$docker_list" > /etc/apt/sources.list.d/docker.list
  apt-get update -q
fi
apt-get install -y -q docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
systemctl enable --now docker
docker --version; docker compose version

step "Tài khoản $DEPLOY_USER (sudo, nhóm docker)"
if ! id "$DEPLOY_USER" >/dev/null 2>&1; then
  useradd --create-home --shell /bin/bash "$DEPLOY_USER"
  echo "  Đã tạo $DEPLOY_USER. Đặt mật khẩu cho sudo: passwd $DEPLOY_USER"
fi
usermod --append --groups sudo,docker "$DEPLOY_USER"
deploy_home=$(getent passwd "$DEPLOY_USER" | cut -d: -f6)
install -d -m 0700 -o "$DEPLOY_USER" -g "$DEPLOY_USER" "$deploy_home/.ssh"
keys=$deploy_home/.ssh/authorized_keys
# Chép khoá của người đang sudo (hoặc của root) nếu deploy chưa có khoá nào.
if [[ ! -s $keys ]]; then
  for src in "$(getent passwd "${SUDO_USER:-root}" | cut -d: -f6)/.ssh/authorized_keys" /root/.ssh/authorized_keys; do
    if [[ -s $src ]]; then install -m 0600 -o "$DEPLOY_USER" -g "$DEPLOY_USER" "$src" "$keys"; echo "  Đã chép khoá SSH từ $src"; break; fi
  done
fi
[[ -s $keys ]] && chown "$DEPLOY_USER:$DEPLOY_USER" "$keys" && chmod 0600 "$keys"

step "Swap $SWAP_SIZE"
if swapon --show=NAME --noheadings | grep -qx /swapfile; then
  echo "  /swapfile đã bật: $(swapon --show=SIZE --noheadings | head -1)"
else
  if [[ ! -e /swapfile ]]; then
    fallocate -l "$SWAP_SIZE" /swapfile || dd if=/dev/zero of=/swapfile bs=1M count=$(( ${SWAP_SIZE%G} * 1024 )) status=progress
    chmod 0600 /swapfile
    mkswap /swapfile
  fi
  swapon /swapfile
fi
grep -Fqx '/swapfile none swap sw 0 0' /etc/fstab || printf '/swapfile none swap sw 0 0\n' >> /etc/fstab

step "Tự cài bản vá bảo mật (unattended-upgrades)"
cat > /etc/apt/apt.conf.d/20auto-upgrades <<'EOF'
APT::Periodic::Update-Package-Lists "1";
APT::Periodic::Unattended-Upgrade "1";
EOF
systemctl enable --now unattended-upgrades apt-daily.timer apt-daily-upgrade.timer
systemctl is-active unattended-upgrades

step "fail2ban cho SSH"
install -d -m 0755 /etc/fail2ban/jail.d
cat > /etc/fail2ban/jail.d/sshd.local <<'EOF'
[sshd]
enabled = true
EOF
systemctl enable fail2ban
systemctl restart fail2ban
systemctl is-active fail2ban

step "SSH: chỉ khoá công khai, root chỉ bằng khoá"
conf=/etc/ssh/sshd_config.d/00-listing-guard-hardening.conf
want=$'PubkeyAuthentication yes\nPasswordAuthentication no\nKbdInteractiveAuthentication no\nPermitRootLogin prohibit-password'
current=$(sshd -T 2>/dev/null | grep -Ei '^(passwordauthentication|kbdinteractiveauthentication|permitrootlogin) ' | sort | tr '\n' ' ')
if [[ $SSH_HARDEN == no ]]; then
  echo "  Bỏ qua (SSH_HARDEN=no). Hiện tại: $current"
elif [[ -f $conf && $(cat "$conf") == "$want" ]] && sshd -T | grep -qi '^passwordauthentication no$'; then
  echo "  Đã áp dụng từ trước: $current"
else
  # Không tự khoá mình: deploy phải có khoá SSH trước khi tắt mật khẩu.
  [[ -s $keys ]] || die "$keys trống: thêm khoá công khai cho $DEPLOY_USER trước, rồi chạy lại. (Chưa đổi SSH.)"
  install -d -m 0755 /etc/ssh/sshd_config.d
  printf '%s\n' "$want" > "$conf.new"
  mv "$conf.new" "$conf"
  if ! sshd -t; then rm -f "$conf"; die "sshd -t báo lỗi, đã gỡ file cấu hình mới. SSH không đổi."; fi
  if [[ $SSH_HARDEN == ask ]]; then
    cat <<EOF

  Cấu hình mới hợp lệ (sshd -t OK) nhưng CHƯA reload. Trước khi reload:
    1. GIỮ NGUYÊN cửa sổ SSH này.
    2. Mở cửa sổ MỚI và đăng nhập bằng khoá:  ssh $DEPLOY_USER@<IP-máy>
    3. Trong cửa sổ mới chạy:  sudo -v   (để chắc sudo của $DEPLOY_USER hoạt động)
  Gõ "ok" khi cả hai bước vào được. Gõ khác để gỡ cấu hình mới và dừng.
EOF
    read -r -p "  Xác nhận: " answer
    if [[ $answer != ok ]]; then rm -f "$conf"; die "Không xác nhận: đã gỡ $conf, SSH không đổi."; fi
  fi
  systemctl reload ssh || systemctl restart ssh
  echo "  Đã reload sshd: $(sshd -T | grep -Ei '^(passwordauthentication|kbdinteractiveauthentication|permitrootlogin) ' | sort | tr '\n' ' ')"
  echo "  Mở thêm một cửa sổ SSH mới để kiểm tra lần nữa trước khi đóng cửa sổ này."
fi

step "Xong"
cat <<EOF
  Đăng nhập lại bằng $DEPLOY_USER để nhóm docker có hiệu lực, rồi làm tiếp docs/deploy-vps.md mục 4 (clone repo, .env).
  Không có cổng ứng dụng nào được mở.
EOF
