#!/data/data/com.termux/files/usr/bin/bash
# Restart only the passive observer (flowpilot keeps running).
pkill -f observar.py; sleep 1
proot-distro login ubuntu-jammy-fd -- bash -c 'cd /root/flowpilot && source ./.env && export ANDROID_DATA= && python3.9 /sdcard/Download/prexpilot/observar.py' > /sdcard/Download/prexpilot/observar.log 2>&1
echo MEDICION-TERMINADA
