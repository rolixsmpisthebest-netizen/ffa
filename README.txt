SKRtp dialog patch
==================
Replaces two things in SKRtp 1.0.13 and leaves everything else (and all config files) alone:
  1. /rtp menu  -> native Minecraft dialog (Paper 1.21.7+), buttons come from menu-rtp.yml
  2. teleport   -> chunks around the destination are loaded urgently BEFORE you arrive

Build: push this folder to a GitHub repo, open Actions, download "SKRtp-dialog" -> SKRtp-dialog.jar.
Put SKRtp-dialog.jar in plugins/ instead of the original SKRtp jar.

Optional new keys for settings.yml (defaults are used if you don't add them):
  menu:
    dialog-title: '&7Random Teleport'
    dialog-text: '&7Select a world destination below to teleport:'
  teleport:
    preload-radius: 2               # 2 = 5x5 chunks around the spot, 0 = off
    preload-timeout-seconds: 5
