# Settings for deploy-exe.ps1. Copy outside the repo, fill in, and pass with -Config.
@{
    # A worktree of this repo the script owns: it is checked out detached at each build.
    Worktree   = 'D:\workspace\dittoCAD-exe'
    # Where the launcher dittoCAD.exe, current.txt and images\<time>\ go.
    Install    = 'D:\workspace\dittoCAD\dittocad-desktop\build\launch4j'
    # The JDK the app image ships (jlinked from it).
    RuntimeJdk = 'D:/workspace/zz-scratch/exe-jdk28/jdk-28'
    # State, logs, failed-<time> evidence and the built launcher.
    StateDir   = 'D:\workspace\zz-scratch\exe-deploy'
    # Optional: where the portable exes go (dittoCAD.exe with Java bundled, dittoCAD-nojre.exe), a folder outside
    # every checkout and build folder, so a taskbar pin of it keeps working.
    PortableDir = 'D:\workspace\dittoCAD-dist'
    # Optional: the launcher's icon.
    Icon       = ''
    # Optional: STEP files the window and UI checks open after the sample, and the AOT cache is trained on. Only read.
    StepFiles  = @()
    # Optional: face moves that once crashed the app; each must finish (a refusal is fine).
    # @{ File = '<step file>'; Solid = 27; Face = 'face48'; Pull = '0.5' }
    FaceMoves  = @()
}
