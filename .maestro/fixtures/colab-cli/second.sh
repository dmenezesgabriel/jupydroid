#!/bin/sh
# A second process, after an app kill/relaunch and an APK upgrade, reads the stored keyring token
# with no new sign-in. Results land in jd165-second.out for the driver.
exec > jd165-second.out 2>&1
python3 - <<'PY'
import keyring
print("backend=" + type(keyring.get_keyring()).__name__)
print("read=" + str(keyring.get_password("jd165-test", "token")))
print("missing=" + str(keyring.get_password("jd165-test", "absent")))
PY
echo "keyring-rc=$?"
echo "jd165-second-done"
