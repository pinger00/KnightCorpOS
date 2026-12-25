#!/data/data/com.termux/files/usr/bin/bash
# Flowpilot bench without a car. No sshd, no Termux external-apps switch.
exec > /sdcard/Download/prexpilot/prexrun.log 2>&1
set -x
pkill -f "prexpilot/prexrun.sh"; pkill -f observar.py; pkill -f registro_viaje.py; pkill -f dummy_publishers; pkill -f flowinit; tmux kill-server 2>/dev/null; sleep 3
termux-wake-lock 2>/dev/null
proot-distro login ubuntu-jammy-fd --no-kill-on-exit -- bash -c '
set -x
for v in $(env | grep -o "^ANDROID[A-Z_]*"); do unset $v; done
export PIP_NO_CACHE_DIR=1 PATH=$PATH:/usr/local/bin
cd /root/flowpilot
[ -f /sdcard/Download/prexpilot/dummy_publishers.py ] && cp /sdcard/Download/prexpilot/dummy_publishers.py scripts/dummy_publishers.py   # PrexPilot version (GPS speed)
grep -q fyi.knightcorp.prexpilot selfdrive/manager/flowinitd.py || sed -i "s/^    \"ai.flow.android\",  # android$/&\n    \"fyi.knightcorp.prexpilot\",\n    \"fyi.knightcorp.\",/" selfdrive/manager/flowinitd.py
git remote set-url origin file:///root/local   # not "official": no Sentry crash reports
bash flowpilot_env.sh; source ./.env
python3.9 -m pip install -e . -q
export ANDROID_DATA=   # flowpilot: is_android() checks that it exists (empty, as its boot script does; pip breaks if it is /data)
export SIMULATION=1 USE_SNPE=0 PASSIVE=0 ZMQ_MESSAGING_PROTOCOL=TCP
tmux new-session -d -s flowpilot "flowinit 2>&1 | tee /sdcard/Download/prexpilot/flowinit.log"; sleep 2; tmux ls
sleep 40
nohup python3.9 scripts/dummy_publishers.py > /sdcard/Download/prexpilot/dummy.log 2>&1 &
python3.9 /sdcard/Download/prexpilot/registro_viaje.py   # trip log until stopped (benchmarks: bash /sdcard/m.sh)
echo BENCH-DONE
'
