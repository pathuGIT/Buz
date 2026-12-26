; Installer for Buz. Built by build.ps1.
#define Javaw "{app}\runtime\bin\javaw.exe"
#define Run "-Xmx128m -XX:+UseSerialGC -jar Buz.jar"

[Setup]
AppId={{7B0C2E4A-3D51-4F7E-9C8B-B00000000001}
AppName=Buz
AppVersion={#AppVersion}
AppPublisher=Buz contributors
DefaultDirName={localappdata}\Programs\Buz
DisableProgramGroupPage=yes
DisableDirPage=yes
PrivilegesRequired=lowest
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=10.0
OutputDir=..\dist
OutputBaseFilename=Buz-Setup
SetupIconFile=..\build\app\buz.ico
UninstallDisplayIcon={app}\buz.ico
Compression=lzma2
SolidCompression=yes
VersionInfoProductName=Buz
VersionInfoVersion={#AppVersion}
VersionInfoProductVersion={#AppVersion}

[Tasks]
Name: "autostart"; Description: "Start Buz with Windows (uses some memory all the time)"
Name: "desktopicon"; Description: "Create a desktop icon"

[Files]
Source: "..\build\app\*"; DestDir: "{app}"; Flags: recursesubdirs ignoreversion

[Icons]
Name: "{autoprograms}\Buz"; Filename: "{#Javaw}"; Parameters: "{#Run} --tray"; WorkingDir: "{app}"; IconFilename: "{app}\buz.ico"
Name: "{autodesktop}\Buz"; Filename: "{#Javaw}"; Parameters: "{#Run} --tray"; WorkingDir: "{app}"; IconFilename: "{app}\buz.ico"; Tasks: desktopicon
Name: "{userstartup}\Buz"; Filename: "{#Javaw}"; Parameters: "{#Run} --tray --no-browser"; WorkingDir: "{app}"; IconFilename: "{app}\buz.ico"; Tasks: autostart

[InstallDelete]
; Forget an earlier "start with Windows" choice; the task above adds it again if ticked.
Type: files; Name: "{userstartup}\Buz.lnk"

[Run]
Filename: "{#Javaw}"; Parameters: "{#Run} --tray"; WorkingDir: "{app}"; Description: "Open Buz now"; Flags: postinstall nowait skipifsilent

[UninstallRun]
Filename: "{#Javaw}"; Parameters: "{#Run} --quit"; WorkingDir: "{app}"; Flags: waituntilterminated; RunOnceId: "QuitBuz"

[UninstallDelete]
Type: filesandordirs; Name: "{localappdata}\Buz"

[Code]
// Close a running Buz before its files are replaced by a newer version.
function PrepareToInstall(var NeedsRestart: Boolean): String;
var
  Code: Integer;
begin
  if FileExists(ExpandConstant('{app}\Buz.jar')) then
    Exec(ExpandConstant('{app}\runtime\bin\javaw.exe'), '-jar Buz.jar --quit',
      ExpandConstant('{app}'), SW_HIDE, ewWaitUntilTerminated, Code);
  Result := '';
end;
