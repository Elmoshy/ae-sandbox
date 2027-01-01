#define AppName "Æ SANDBOX"
#define AppVersion "1.0.0"
#define AppPublisher "Elmoshy"
#define AppExe "Æ SANDBOX.exe"
#define AppId "{{6C1F3B42-8D1E-4A57-9C0B-7E2F5A9D4B31}"

[Setup]
AppId={#AppId}
AppName={#AppName}
AppVersion={#AppVersion}
AppPublisher={#AppPublisher}
DefaultDirName={autopf}\{#AppName}
DefaultGroupName={#AppName}
DisableProgramGroupPage=yes
OutputDir=..\dist
OutputBaseFilename=AESandbox-Setup-1.0.0
SetupIconFile=..\pc\assets\aespeaker.ico
UninstallDisplayIcon={app}\{#AppExe}
UninstallDisplayName={#AppName}
Compression=lzma2/max
SolidCompression=yes
WizardStyle=modern
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
PrivilegesRequired=admin
CloseApplications=yes
RestartApplications=no

[Languages]
Name: "en"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "desktopicon"; Description: "Create a desktop shortcut"; GroupDescription: "Shortcuts:"
Name: "autostart"; Description: "Start {#AppName} with Windows"; GroupDescription: "Startup:"

[Files]
Source: "..\dist\windows\{#AppExe}"; DestDir: "{app}"; Flags: ignoreversion
Source: "..\dist\windows\PROTOCOL.md"; DestDir: "{app}"; Flags: ignoreversion
Source: "..\dist\windows\README.md"; DestDir: "{app}"; Flags: ignoreversion

[Icons]
Name: "{group}\{#AppName}"; Filename: "{app}\{#AppExe}"
Name: "{group}\{#AppName} live log"; Filename: "http://127.0.0.1:48484/"
Name: "{autodesktop}\{#AppName}"; Filename: "{app}\{#AppExe}"; Tasks: desktopicon

[Run]
Filename: "{sys}\schtasks.exe"; Parameters: "/Delete /TN AESpeakerV2Server /F"; Flags: runhidden; StatusMsg: "Removing the previous startup entry..."
Filename: "{app}\{#AppExe}"; Parameters: "--elevated-setup"; Flags: runhidden waituntilterminated; Tasks: autostart; StatusMsg: "Registering startup..."
Filename: "{app}\{#AppExe}"; Description: "Launch {#AppName}"; Flags: nowait postinstall skipifsilent

[UninstallRun]
Filename: "{sys}\schtasks.exe"; Parameters: "/Delete /TN AESpeakerV2Server /F"; Flags: runhidden; RunOnceId: "DelAutostart"

[Code]
procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
begin
  if CurUninstallStep = usPostUninstall then
  begin
    MsgBox('Your settings and logs stay in %LOCALAPPDATA%\AESpeaker and your photos in Pictures\Æ SANDBOX.', mbInformation, MB_OK);
  end;
end;
