' ---------------------------------------------------------------------------
' Colt Deck host launcher, windowless variant (used by the ColtDeckHost
' scheduled task).
'
' Why this exists: Task Scheduler can only restart a failed task if the task's
' action IS the long-running process. Launching the daemon and returning
' immediately would make the task "complete" straight away, leaving nothing to
' supervise. So this waits for the daemon (bWaitOnReturn = True) and passes its
' exit code back, while hiding the console window (intWindowStyle = 0).
' ---------------------------------------------------------------------------

Option Explicit

Dim fso, sh, baseDir, target

Set fso = CreateObject("Scripting.FileSystemObject")
Set sh = CreateObject("WScript.Shell")

baseDir = fso.GetParentFolderName(WScript.ScriptFullName)
target = """" & fso.BuildPath(baseDir, "start-coltdeck.cmd") & """"

' 0 = hidden, True = block until it exits so the exit code is meaningful.
WScript.Quit sh.Run(target, 0, True)
