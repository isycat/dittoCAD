# Settings for deploy-exe.ps1. Copy outside the repo, fill in, and pass with -Config.
@{
    # A worktree of this repo the script owns: it is checked out detached at each build.
    Worktree   = 'D:\workspace\dittoCAD-exe'
    # The JDK the app image ships (jlinked from it).
    RuntimeJdk = 'D:/workspace/zz-scratch/exe-jdk28/jdk-28'
    # State, logs, failed-<time> evidence and the packed exe before it is installed.
    StateDir   = 'D:\workspace\zz-scratch\exe-deploy'
    # The only install: where dittoCAD.exe (the app with its Java runtime, one file) goes, a folder outside every
    # checkout and build folder, so a taskbar pin of it keeps working. Leave it out to only build and check.
    PortableDir = 'D:\workspace\dittoCAD-dist'
    # Optional: the exe's icon.
    Icon       = ''
    # Optional: STEP files the window and UI checks open after the sample, and the AOT cache is trained on. Only read.
    StepFiles  = @()
    # Optional: face moves that once crashed the app; each must finish (a refusal is fine).
    # @{ File = '<step file>'; Solid = 27; Face = 'face48'; Pull = '0.5' }
    FaceMoves  = @()
    # Optional: edits the UI check makes on a file, off-screen, each of which must stand: not refused, the volume whole,
    # changed and meshed after every step (UiEdits.kt). 'ball-cut' cuts a pocket into the first ball and moves it
    # towards the pole; 'face-drag:<volume>/<face>:<mm>' drags that face's press-pull handle in steps; 'sketch-bar' opens a
    # sketch and reads its bar; 'pattern-parts' patterns a part along another part's straight edge (UiBarChecks.kt).
    # 'rotate-volume' and 'turn-face-twice' (UiTurnChecks.kt), 'rotate-face-about-edge' and 'rotate-about-pivot'
    # (UiPivotChecks.kt), 'move-element-with-rotated-face' (UiElementChecks.kt), 'suppress-several'
    # (UiReportChecks.kt) build their own model and run on every deploy unasked. 'assembly-reports' (UiReportChecks.kt)
    # reads an assembly with collisions, instances and assemblies (the RC buggy): its warnings, the inspector's marks and
    # links, Ctrl on a face adding a part. It opens the file on its own, the engine behind, and waits up to 5 minutes for
    # the collision search's first warnings. 'stands-as-filed' (UiStandsAsFiled.kt) opens an assembly looked at whole and
    # checks every solid is drawn where the file places it and the view opens upright; give each assembly its own entry.
    # @{ File = '<step file>'; Edits = @('ball-cut', 'sketch-bar', 'pattern-parts') }
    # @{ File = '<assembly step file>'; Edits = @('assembly-reports', 'delete-linked') }
    # @{ File = '<assembly step file>'; Edits = @('stands-as-filed') }
    UiEdits    = @()
    # Optional: how many checks run at once after the install (3 unless set).
    CheckParallel = 3
    # Optional: keep the worktree's Gradle daemon warm between deploys; it quits by itself after gradle.properties'
    # idle time. Without it each build starts and stops a daemon of its own.
    GradleDaemon = $false
}
