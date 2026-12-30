# Stop live typing on manual edit

Current: after a keyboard edit, live mode stops writing to the field but keeps recording and copies later speech to the clipboard.

Expected:
- Typing, deleting or pasting stops the mic and session immediately and returns the control to idle.
- The field stays exactly as edited. Nothing more is written or copied to the clipboard, including late results.
- Show a "Live typing stopped" toast.
- The app's own ACTION_SET_TEXT updates must not count as manual edits.
- Record mode and field-switch behaviour stay unchanged.
