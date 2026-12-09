import json, sys

LG_EXPECTED = ["UP", "DOWN", "LEFT", "RIGHT", "ENTER", "BACK", "HOME", "MENU", "INFO",
               "VOLUMEUP", "VOLUMEDOWN", "MUTE", "CHANNELUP", "CHANNELDOWN",
               "PLAY", "PAUSE", "STOP", "REWIND", "FASTFORWARD"]
SS_EXPECTED = ["KEY_UP", "KEY_DOWN", "KEY_LEFT", "KEY_RIGHT", "KEY_ENTER", "KEY_RETURN",
               "KEY_HOME", "KEY_MENU", "KEY_INFO", "KEY_VOLUP", "KEY_VOLDOWN", "KEY_MUTE",
               "KEY_CHUP", "KEY_CHDOWN", "KEY_PLAY", "KEY_PAUSE", "KEY_STOP", "KEY_REWIND",
               "KEY_FF", "KEY_BACK", "KEY_BACK", "KEY_ENTER", "KEY_POWER"]

fails = []

lg = json.load(open("/tmp/sadektv-lg.json"))
ptr = [e["msg"]["name"] for e in lg if e["event"] == "ptr-command"]
if ptr != LG_EXPECTED:
    fails.append("LG pointer buttons: %r" % (ptr,))
reqs = [(e["uri"], e.get("payload")) for e in lg if e["event"] == "lg-request"]
want = [("ssap://com.webos.service.ime/insertText", {"text": "مرحبا", "replace": 0}),
        ("ssap://com.webos.service.ime/deleteCharacters", {"count": 2}),
        ("ssap://com.webos.service.ime/sendEnterKey", {}),
        ("ssap://system/turnOff", None)]
if reqs != want:
    fails.append("LG ssap requests: %r" % (reqs,))
regs = [e for e in lg if e["event"] == "lg-register"]
if not regs or not (regs[0].get("pairingType") == "PROMPT"
                    and regs[0].get("hasClientKey") is False):
    fails.append("LG register payload missing PROMPT/no-client-key: %r" % (regs[:1],))
if not (regs and regs[0].get("signed") is False
        and regs[0].get("hasInputText") and regs[0].get("hasMouseKb")):
    fails.append("LG first register is not the signature-free manifest with the input permissions: %r"
                 % (regs[:1],))
lg4 = json.load(open("/tmp/sadektv-lg403.json"))
regs4 = [e for e in lg4 if e["event"] == "lg-register"]
if len(regs4) < 2:
    fails.append("403 run: expected a retry after the blacklist error, saw %d register(s)" % len(regs4))
else:
    if regs4[0].get("signed") is not False:
        fails.append("403 run: first attempt should be the signature-free manifest")
    if regs4[1].get("signed") is not True or regs4[1].get("signedNames") != 3:
        fails.append("403 run: retry should be the signed manifest with 3 localizedAppNames: %r" % (regs4[1],))
ptr4 = [e["msg"]["name"] for e in lg4 if e["event"] == "ptr-command"]
if ptr4 != LG_EXPECTED:
    fails.append("403 run: buttons after the retry: %r" % (ptr4,))
if any(e["event"] == "ptr-bad-frame" for e in lg4):
    fails.append("403 run: bad pointer frames")
if not any(e["event"] == "ptr-handshake" for e in lg):
    fails.append("LG pointer socket never opened")
if any(e["event"] == "ptr-bad-frame" for e in lg):
    fails.append("LG pointer frames the TV would ignore: %r" % [e["raw"] for e in lg if e["event"] == "ptr-bad-frame"][:3])
if any(e["event"] == "ASSERT" for e in lg):
    fails.append("LG fake TV assertion: %r" % [e for e in lg if e["event"] == "ASSERT"])

ss = json.load(open("/tmp/sadektv-ss.json"))
keys = [e["key"] for e in ss if e["event"] == "ss-key"]
if keys != SS_EXPECTED:
    fails.append("Samsung keys: %r" % (keys,))
texts = [e["text"] for e in ss if e["event"] == "ss-text"]
if texts != ["مرحبا"]:
    fails.append("Samsung text: %r" % (texts,))
if not any(e["event"] == "ss-name" and e.get("decoded") == "Instinct Remote" for e in ss):
    fails.append("Samsung name= query not base64 of the app name")
if any(e["event"] == "ASSERT" for e in ss):
    fails.append("Samsung fake TV assertion: %r" % [e for e in ss if e["event"] == "ASSERT"])

if fails:
    print("FAILED")
    for f in fails:
        print("  -", f)
    sys.exit(1)
print("ALL OK: LG register/pairing/pointer/keys/text and Samsung keys/text match the expected protocol")
