; setup.exe of L2 Single Player (ADR-2017): the launcher and the files of the project in one file. Built by build_setup.ps1, which gives
; every define below; checked without a player by tools\setup_test\SetupExeTest.ps1.
;
;  - A new or an empty folder gets the files of the project, then the launcher. A folder where the project is already gets the launcher
;    only: nothing else there is touched. A folder with other files is refused.
;  - While the files of the project are being put, l2sp-setup-unfinished.txt lies in the folder: a setup that was stopped is done anew.
;  - setup\logs\l2sp_setup.ini says that this setup has made the game folder, and which one. Only then the uninstaller may offer to
;    delete the folder with the world: a folder the player had before, or a copy of it, is never deleted.
;  - The uninstaller renames the folder first: Windows refuses while anything inside is in use (the world, the base, the game), and then
;    nothing is deleted at all.
;  - An older launcher is never put over a newer one (ADR-2018): the newer one is removed first, by hand. 0.1.0 is above any 0.1.0-beta.N.
;  - No rights of the administrator: everything belongs to the user who runs it.
; Codes of /S: 0 - done, 2 - Windows or a file refused, 3 - the folder does not fit, 4 - the launcher or the world is running, 5 - the
; launcher in the folder is newer than this one.
; The uninstaller with /S keeps the game folder; /S /DELETEGAME deletes it, code 3 - it is not ours to delete.

Unicode true
ManifestDPIAware true
RequestExecutionLevel user
SetCompressor /SOLID lzma

!include MUI2.nsh
!include LogicLib.nsh
!include FileFunc.nsh
!include WordFunc.nsh
!include WinVer.nsh
!include x64.nsh
!include nsDialogs.nsh

!define APP "L2 Single Player"
!define EXE "l2sp-launcher.exe"
!define REMOVER "l2sp-uninstall.exe"
!define FOLDER "L2SinglePlayer"
!define PROJECT_MARK "setup\01_setup.ps1"
!define UNFINISHED "l2sp-setup-unfinished.txt"
!define RECORD "setup\logs\l2sp_setup.ini"
; Characters. The longest name in the project has 104, the server and the game bring longer ones; Windows takes 260.
!define PATH_LIMIT 80

; The harness builds with a key, folders and a WebView2 of its own: the Windows of the developer is not touched.
!ifndef REG_KEY
  !define REG_KEY "Software\Microsoft\Windows\CurrentVersion\Uninstall\${FOLDER}"
!endif
!ifndef DESKTOP_DIR
  !define DESKTOP_DIR "$DESKTOP"
!endif
!ifndef MENU_DIR
  !define MENU_DIR "$SMPROGRAMS"
!endif
!ifndef LAUNCHER_DATA
  !define LAUNCHER_DATA "$LOCALAPPDATA\com.l2singleplayer.launcher"
!endif
!ifndef WEBVIEW_ID
  !define WEBVIEW_ID "{F3017226-FE2A-4295-8BDF-00C3A9A7E4C5}"
!endif

Name "${APP}"
OutFile "${OUT}"
InstallDir "C:\${FOLDER}"
BrandingText "${APP} ${VERSION}"
ShowInstDetails nevershow
ShowUninstDetails nevershow
AllowSkipFiles off
; NSIS would name the size of these files only, and the whole game needs about 30 GB: the launcher checks the disk itself.
SpaceTexts none

; Windows wants four numbers here: 0.1.0-beta.2 is 0.1.0.0 for it, the words below name it in full.
!searchparse "${VERSION}-" "" NUMBERS "-"
VIProductVersion "${NUMBERS}.0"
VIAddVersionKey "ProductName" "${APP}"
VIAddVersionKey "FileDescription" "${APP} setup"
VIAddVersionKey "FileVersion" "${VERSION}"
VIAddVersionKey "ProductVersion" "${VERSION} (${PROJECT_VERSION})"
VIAddVersionKey "LegalCopyright" ""

Var Mode        ; new - the files of the project are put too, launcher - only the launcher
Var FolderWas   ; 1 - the folder is there already
Var Refusal     ; why the folder does not fit; empty - it does
Var RefusalCode ; the code of /S for it
Var LauncherWas ; the version of the launcher in the folder, in its own words
Var MayDelete   ; 1 - this setup made the game folder
Var DeleteGame  ; 1 - the player asked to delete it too
Var DeleteBox

!define MUI_ICON "${ICON}"
!define MUI_UNICON "${ICON}"
!define MUI_WELCOMEFINISHPAGE_BITMAP "${__FILEDIR__}\side.bmp"
!define MUI_ABORTWARNING
!define MUI_WELCOMEPAGE_TITLE "$(WelcomeTitle)"
!define MUI_WELCOMEPAGE_TEXT "$(WelcomeText)"
!insertmacro MUI_PAGE_WELCOME
!define MUI_DIRECTORYPAGE_TEXT_TOP "$(FolderText)"
!define MUI_PAGE_CUSTOMFUNCTION_LEAVE LeaveFolder
!insertmacro MUI_PAGE_DIRECTORY
!insertmacro MUI_PAGE_INSTFILES
!define MUI_FINISHPAGE_TITLE "$(FinishTitle)"
!define MUI_FINISHPAGE_TEXT "$(FinishText)"
!define MUI_FINISHPAGE_RUN "$INSTDIR\${EXE}"
!define MUI_FINISHPAGE_RUN_TEXT "$(FinishRun)"
!insertmacro MUI_PAGE_FINISH

UninstPage custom un.AskPage un.LeaveAskPage
!insertmacro MUI_UNPAGE_INSTFILES

; The first one is for a Windows in any other language, as in the launcher itself.
!insertmacro MUI_LANGUAGE "English"
!insertmacro MUI_LANGUAGE "Russian"
!include /CHARSET=UTF8 "words.nsh"

; ---------- the folder ----------

; $R0 - a folder; $R1 = 1 - it has nothing in it.
Function IsEmptyFolder
  StrCpy $R1 1
  FindFirst $R2 $R3 "$R0\*"
  ${DoWhile} $R3 != ""
    ${If} $R3 != "."
    ${AndIf} $R3 != ".."
      StrCpy $R1 0
      ${ExitDo}
    ${EndIf}
    FindNext $R2 $R3
  ${Loop}
  FindClose $R2
FunctionEnd

; $R1 = 1 - $INSTDIR is X:\... of plain English letters, digits, "_", "-" and ".", without ".." and "\\" and without a dot at the end of a name.
Function IsPlainPath
  StrCpy $R1 0
  StrLen $R4 $INSTDIR
  StrCpy $R2 0
  ${DoWhile} $R2 < $R4
    StrCpy $R3 $INSTDIR 1 $R2
    ${If} $R2 != 1
      StrCpy $R6 0
      ${Do}
        StrCpy $R7 "abcdefghijklmnopqrstuvwxyz0123456789_-.\" 1 $R6
        ${If} $R7 == ""
          Return
        ${EndIf}
        ${If} $R7 == $R3
          ${ExitDo}
        ${EndIf}
        IntOp $R6 $R6 + 1
      ${Loop}
    ${EndIf}
    IntOp $R2 $R2 + 1
    ${If} $R3 == "."
      StrCpy $R7 $INSTDIR 1 $R2
      ${If} $R7 == ""
      ${OrIf} $R7 == "."
      ${OrIf} $R7 == "\"
        Return
      ${EndIf}
    ${ElseIf} $R3 == "\"
      StrCpy $R7 $INSTDIR 1 $R2
      ${If} $R7 == "\"
        Return
      ${EndIf}
    ${EndIf}
  ${Loop}
  StrCpy $R1 1
FunctionEnd

; $R0 - a program; $LauncherWas - its version in its own words; empty - it has none.
Function ReadVersion
  StrCpy $LauncherWas ""
  System::Call '$SYSDIR\version.dll::GetFileVersionInfoSizeW(w R0, *i) i .R1'
  ${If} $R1 = 0
    Return
  ${EndIf}
  System::Alloc $R1
  Pop $R2
  System::Call '$SYSDIR\version.dll::GetFileVersionInfoW(w R0, i 0, i R1, p R2) i .R3'
  ${If} $R3 != 0
    ; The words are kept by the language and the letters of the file.
    System::Call '$SYSDIR\version.dll::VerQueryValueW(p R2, w "\VarFileInfo\Translation", *p .R4, *i .R5) i .R3'
    ${If} $R3 != 0
    ${AndIf} $R5 >= 4
      System::Call '*$R4(&i2 .R6, &i2 .R7)'
      IntFmt $R6 "%04x" $R6
      IntFmt $R7 "%04x" $R7
      System::Call '$SYSDIR\version.dll::VerQueryValueW(p R2, w "\StringFileInfo\$R6$R7\ProductVersion", *p .R4, *i .R5) i .R3'
      ${If} $R3 != 0
      ${AndIf} $R5 > 0
        System::Call 'kernel32::lstrcpynW(w .R8, p R4, i 64)'
        StrCpy $LauncherWas $R8
      ${EndIf}
    ${EndIf}
  ${EndIf}
  System::Free $R2
FunctionEnd

; $R0 - "0.1.0-beta.2" or "0.1.0"; $R1 - four numbers, 0.1.0.2 and 0.1.0.999999999; empty - it is written in some other way.
Function ToNumbers
  StrCpy $R1 ""
  StrCpy $R2 $R0
  StrCpy $R3 "999999999"
  StrCpy $R4 0
  ${Do}
    StrCpy $R5 $R0 1 $R4
    ${If} $R5 == "-"
      StrCpy $R2 $R0 $R4
      StrCpy $R3 $R0 "" $R4
      StrCpy $R5 $R3 6
      ${If} $R5 != "-beta."
        Return
      ${EndIf}
      StrCpy $R3 $R3 "" 6
      ${ExitDo}
    ${EndIf}
    IntOp $R4 $R4 + 1
  ${LoopUntil} $R5 == ""
  StrCpy $R2 "$R2.$R3"
  ; $R6 - dots, $R7 - digits after the last one.
  StrCpy $R4 0
  StrCpy $R6 0
  StrCpy $R7 0
  ${Do}
    StrCpy $R5 $R2 1 $R4
    ${If} $R5 == "."
    ${OrIf} $R5 == ""
      ${If} $R7 = 0
      ${OrIf} $R7 > 9
        Return
      ${EndIf}
      StrCpy $R7 0
      ${If} $R5 == ""
        ${ExitDo}
      ${EndIf}
      IntOp $R6 $R6 + 1
    ${Else}
      StrCpy $R8 0
      ${DoWhile} $R8 < 10
        ${If} $R5 == $R8
          ${ExitDo}
        ${EndIf}
        IntOp $R8 $R8 + 1
      ${Loop}
      ${If} $R8 = 10
        Return
      ${EndIf}
      IntOp $R7 $R7 + 1
    ${EndIf}
    IntOp $R4 $R4 + 1
  ${Loop}
  ${If} $R6 = 3
    StrCpy $R1 $R2
  ${EndIf}
FunctionEnd

; $R1 = 1 - the launcher in $INSTDIR is newer than this one. A version that cannot be read stops nothing: such a file is no launcher of ours.
Function IsOlderThanThere
  StrCpy $R0 "$INSTDIR\${EXE}"
  Call ReadVersion
  StrCpy $R0 $LauncherWas
  Call ToNumbers
  StrCpy $R9 $R1
  ${If} $R9 == ""
    StrCpy $R1 0
    Return
  ${EndIf}
  StrCpy $R0 "${VERSION}"
  Call ToNumbers
  ${VersionCompare} $R9 $R1 $R1
FunctionEnd

; $INSTDIR is looked at: $Refusal - why it does not fit, else $Mode and $FolderWas.
Function CheckFolder
  StrCpy $Refusal ""
  StrCpy $RefusalCode 3
  ; "D:\Games\" is "D:\Games"
  ${Do}
    StrCpy $R0 $INSTDIR 1 -1
    StrLen $R1 $INSTDIR
    ${If} $R0 != "\"
    ${OrIf} $R1 <= 3
      ${ExitDo}
    ${EndIf}
    StrCpy $INSTDIR $INSTDIR -1
  ${Loop}
  ; "Browse" puts \L2SinglePlayer after the chosen folder - wrong when the chosen one is the game itself.
  ${GetParent} $INSTDIR $R4
  ${GetFileName} $INSTDIR $R5
  ${If} $R5 == "${FOLDER}"
  ${AndIf} ${FileExists} "$R4\${PROJECT_MARK}"
  ${AndIfNot} ${FileExists} "$INSTDIR\*.*"
    StrCpy $INSTDIR $R4
  ${EndIf}
  StrCpy $R0 $INSTDIR 2 1
  StrLen $R1 $INSTDIR
  ${If} $R0 != ":\"
  ${OrIf} $R1 <= 3
    StrCpy $Refusal "$(NoDisk)"
    Return
  ${EndIf}
  ${If} $R1 > ${PATH_LIMIT}
    StrCpy $Refusal "$(TooLong)"
    Return
  ${EndIf}
  Call IsPlainPath
  ${If} $R1 = 0
    StrCpy $Refusal "$(BadLetters)"
    Return
  ${EndIf}
  StrLen $R1 "$WINDIR\"
  StrCpy $R0 "$INSTDIR\" $R1
  ${If} $R0 == "$WINDIR\"
    StrCpy $Refusal "$(OfWindows)"
    Return
  ${EndIf}
  ; 3 - a disk of this computer, 2 - one that is taken out; a network place holds neither a base nor a server.
  StrCpy $R0 $INSTDIR 3
  System::Call 'kernel32::GetDriveType(t R0) i .R1'
  ${If} $R1 != 3
  ${AndIf} $R1 != 2
    StrCpy $Refusal "$(NoDisk)"
    Return
  ${EndIf}
  StrCpy $Mode "new"
  StrCpy $FolderWas 0
  ${If} ${FileExists} "$INSTDIR\*.*"
    StrCpy $FolderWas 1
    ${IfNot} ${FileExists} "$INSTDIR\${UNFINISHED}"
      ${If} ${FileExists} "$INSTDIR\${PROJECT_MARK}"
        StrCpy $Mode "launcher"
      ${Else}
        StrCpy $R0 $INSTDIR
        Call IsEmptyFolder
        ${If} $R1 = 0
          StrCpy $Refusal "$(NotEmpty)"
          Return
        ${EndIf}
      ${EndIf}
    ${EndIf}
  ${ElseIf} ${FileExists} "$INSTDIR"
    StrCpy $Refusal "$(NotEmpty)"
    Return
  ${EndIf}
  ${If} ${FileExists} "$INSTDIR\${EXE}"
    Call IsOlderThanThere
    ${If} $R1 = 1
      StrCpy $Refusal "$(Older)"
      StrCpy $RefusalCode 5
      Return
    ${EndIf}
  ${EndIf}
  ; Can anything be written there?
  ClearErrors
  CreateDirectory "$INSTDIR"
  ${IfNot} ${Errors}
    FileOpen $R0 "$INSTDIR\l2sp-setup-try.tmp" w
    ${IfNot} ${Errors}
      FileClose $R0
      Delete "$INSTDIR\l2sp-setup-try.tmp"
    ${Else}
      SetErrors
    ${EndIf}
  ${Else}
    SetErrors
  ${EndIf}
  ${If} ${Errors}
    StrCpy $Refusal "$(NoRights)"
  ${EndIf}
  ${If} $FolderWas = 0
    RMDir "$INSTDIR"
  ${EndIf}
FunctionEnd

Function LeaveFolder
  Call CheckFolder
  FindWindow $R0 "#32770" "" $HWNDPARENT
  GetDlgItem $R0 $R0 1019
  SendMessage $R0 ${WM_SETTEXT} 0 "STR:$INSTDIR"
  ${If} $Refusal != ""
    MessageBox MB_OK|MB_ICONEXCLAMATION "$Refusal"
    Abort
  ${EndIf}
  ${If} $Mode == "launcher"
    ${IfNot} ${Cmd} `MessageBox MB_OKCANCEL|MB_ICONINFORMATION "$(OnlyLauncher)" IDOK`
      Abort
    ${EndIf}
  ${EndIf}
FunctionEnd

Function .onInit
  ${IfNot} ${RunningX64}
  ${OrIfNot} ${AtLeastWin10}
    MessageBox MB_OK|MB_ICONSTOP "$(OldWindows)" /SD IDOK
    SetErrorLevel 2
    Quit
  ${EndIf}
  ; The folder of the command, /D=<folder>: NSIS puts its own default instead of a disk, a file or a wrong name without a word.
  System::Call 'kernel32::GetCommandLine() t .R0'
  StrCpy $R1 0
  StrCpy $R3 ""
  ${Do}
    StrCpy $R2 $R0 4 $R1
    ${If} $R2 S== " /D="
      IntOp $R1 $R1 + 4
      StrCpy $R3 $R0 "" $R1
    ${EndIf}
    IntOp $R1 $R1 + 1
  ${LoopUntil} $R2 == ""
  ${If} $R3 != ""
    ${If} $INSTDIR == "C:\${FOLDER}"
    ${AndIf} $R3 != "C:\${FOLDER}"
    ${AndIf} ${Silent}
      SetErrorLevel 3
      Quit
    ${EndIf}
  ; Once more over the game that is there already.
  ${ElseIf} $INSTDIR == "C:\${FOLDER}"
    ReadRegStr $R0 HKCU "${REG_KEY}" "InstallLocation"
    ${If} $R0 != ""
    ${AndIf} ${FileExists} "$R0\${PROJECT_MARK}"
      StrCpy $INSTDIR $R0
    ${EndIf}
  ${EndIf}
  ${If} ${Silent}
    Call CheckFolder
    ${If} $Refusal != ""
      SetErrorLevel $RefusalCode
      Quit
    ${EndIf}
  ${EndIf}
FunctionEnd

; ---------- the setup ----------

; The file of the launcher is held by the launcher, and by its watchman as long as the world runs.
!macro WaitForLauncher
  ${If} ${FileExists} "$INSTDIR\${EXE}"
    ${Do}
      ClearErrors
      FileOpen $R0 "$INSTDIR\${EXE}" a
      ${IfNot} ${Errors}
        FileClose $R0
        ${ExitDo}
      ${EndIf}
      ${IfNot} ${Cmd} `MessageBox MB_RETRYCANCEL|MB_ICONEXCLAMATION "$(LauncherRuns)" /SD IDCANCEL IDRETRY`
        SetErrorLevel 4
        Abort
      ${EndIf}
    ${Loop}
  ${EndIf}
!macroend

Function Failed
  MessageBox MB_OK|MB_ICONSTOP "$(NotWritten)" /SD IDOK
  SetErrorLevel 2
  Abort
FunctionEnd

; $R1 = 1 - WebView2 is in this Windows.
Function HasWebView
  StrCpy $R1 0
  ReadRegStr $R0 HKLM "SOFTWARE\WOW6432Node\Microsoft\EdgeUpdate\Clients\${WEBVIEW_ID}" "pv"
  ${If} $R0 == ""
  ${OrIf} $R0 == "0.0.0.0"
    ReadRegStr $R0 HKCU "Software\Microsoft\EdgeUpdate\Clients\${WEBVIEW_ID}" "pv"
  ${EndIf}
  ${If} $R0 != ""
  ${AndIf} $R0 != "0.0.0.0"
    StrCpy $R1 1
  ${EndIf}
FunctionEnd

Section
  !insertmacro WaitForLauncher
  ClearErrors
  SetOutPath "$INSTDIR"
  ${If} ${Errors}
    Call Failed
  ${EndIf}
  ${If} $Mode == "new"
    FileOpen $R0 "$INSTDIR\${UNFINISHED}" w
    FileWrite $R0 "The setup of ${APP} was stopped here: run it once more.$\r$\n"
    FileClose $R0
    DetailPrint "$(PutsProject)"
    SetDetailsPrint none
    SetOverwrite on
    File /r "${PAYLOAD}\*"
    SetDetailsPrint both
    CreateDirectory "$INSTDIR\setup\logs"
    WriteINIStr "$INSTDIR\${RECORD}" "setup" "made" "$INSTDIR"
    ${If} ${Errors}
      Call Failed
    ${EndIf}
    Delete "$INSTDIR\${UNFINISHED}"
  ${EndIf}
  ClearErrors
  SetOutPath "$INSTDIR"
  File "/oname=${EXE}" "${LAUNCHER}"
  WriteUninstaller "$INSTDIR\${REMOVER}"
  ${If} ${Errors}
    Call Failed
  ${EndIf}
  CreateDirectory "${MENU_DIR}"
  CreateShortCut "${MENU_DIR}\${APP}.lnk" "$INSTDIR\${EXE}"
  CreateShortCut "${DESKTOP_DIR}\${APP}.lnk" "$INSTDIR\${EXE}"
  WriteRegStr HKCU "${REG_KEY}" "DisplayName" "${APP}"
  WriteRegStr HKCU "${REG_KEY}" "DisplayVersion" "${VERSION}"
  WriteRegStr HKCU "${REG_KEY}" "DisplayIcon" "$INSTDIR\${EXE}"
  WriteRegStr HKCU "${REG_KEY}" "Publisher" "${APP}"
  WriteRegStr HKCU "${REG_KEY}" "InstallLocation" "$INSTDIR"
  WriteRegStr HKCU "${REG_KEY}" "UninstallString" '"$INSTDIR\${REMOVER}"'
  WriteRegStr HKCU "${REG_KEY}" "QuietUninstallString" '"$INSTDIR\${REMOVER}" /S'
  WriteRegDWORD HKCU "${REG_KEY}" "NoModify" 1
  WriteRegDWORD HKCU "${REG_KEY}" "NoRepair" 1
  ; The window of the launcher is drawn by WebView2: it is in Windows 11 and in most of Windows 10.
  Call HasWebView
  ${If} $R1 = 0
    DetailPrint "$(PutsWebView)"
    InitPluginsDir
    File "/oname=$PLUGINSDIR\webview2.exe" "${WEBVIEW}"
    ExecWait '"$PLUGINSDIR\webview2.exe" /silent /install' $R2
    Call HasWebView
    ${If} $R1 = 0
      MessageBox MB_OK|MB_ICONEXCLAMATION "$(NoWebView)" /SD IDOK
    ${EndIf}
  ${EndIf}
SectionEnd

; ---------- the uninstaller ----------

; $R0 - a path; $R1 = 1 - it is a link to another place.
Function un.IsLink
  StrCpy $R1 0
  System::Call 'kernel32::GetFileAttributes(t R0) i .R2'
  ${If} $R2 != -1
    IntOp $R2 $R2 & 0x400
    ${If} $R2 != 0
      StrCpy $R1 1
    ${EndIf}
  ${EndIf}
FunctionEnd

Function un.onInit
  StrCpy $DeleteGame 0
  StrCpy $MayDelete 0
  ReadINIStr $R0 "$INSTDIR\${RECORD}" "setup" "made"
  StrLen $R3 $INSTDIR
  ${If} $R0 == $INSTDIR
  ${AndIf} $R3 > 3
  ${AndIf} ${FileExists} "$INSTDIR\${PROJECT_MARK}"
    StrCpy $R0 $INSTDIR
    Call un.IsLink
    ${If} $R1 = 0
      StrCpy $MayDelete 1
    ${EndIf}
  ${EndIf}
  ${If} ${Silent}
    ${GetParameters} $R0
    ClearErrors
    ${GetOptions} $R0 "/DELETEGAME" $R1
    ${IfNot} ${Errors}
      ${If} $MayDelete = 0
        SetErrorLevel 3
        Quit
      ${EndIf}
      StrCpy $DeleteGame 1
    ${EndIf}
  ${EndIf}
FunctionEnd

Function un.AskPage
  !insertmacro MUI_HEADER_TEXT "$(UnTitle)" "$(UnSubtitle)"
  nsDialogs::Create 1018
  Pop $R0
  ${NSD_CreateLabel} 0 0 100% 52u "$(UnText)"
  Pop $R0
  ${If} $MayDelete = 1
    ${NSD_CreateCheckbox} 0 58u 100% 12u "$(UnBox)"
    Pop $DeleteBox
    ${NSD_CreateLabel} 12u 73u 280u 60u "$(UnBoxText)"
    Pop $R0
  ${EndIf}
  GetDlgItem $R0 $HWNDPARENT 1
  SendMessage $R0 ${WM_SETTEXT} 0 "STR:$(UnButton)"
  nsDialogs::Show
FunctionEnd

Function un.LeaveAskPage
  StrCpy $DeleteGame 0
  ${If} $MayDelete = 1
    ${NSD_GetState} $DeleteBox $R0
    ${If} $R0 = ${BST_CHECKED}
      ${IfNot} ${Cmd} `MessageBox MB_YESNO|MB_ICONEXCLAMATION|MB_DEFBUTTON2 "$(UnSure)" IDYES`
        Abort
      ${EndIf}
      StrCpy $DeleteGame 1
    ${EndIf}
  ${EndIf}
FunctionEnd

Section Uninstall
  !insertmacro WaitForLauncher
  ; Out of the folder: the current folder of a program is held too.
  SetOutPath "$TEMP"
  ${If} $DeleteGame = 1
    ; The last character is changed, not one is added: longer names inside could pass the limit of Windows, and rd would stop at them.
    ${For} $R8 0 9
      StrCpy $R7 "~_-0123456" 1 $R8
      StrCpy $R9 $INSTDIR -1
      StrCpy $R9 "$R9$R7"
      ${IfNot} ${FileExists} "$R9"
        ${ExitFor}
      ${EndIf}
    ${Next}
    ${Do}
      ; An antivirus or the file that started us may hold it for a moment.
      ${For} $R8 1 10
        ClearErrors
        Rename "$INSTDIR" "$R9"
        ${IfNot} ${Errors}
          ${ExitFor}
        ${EndIf}
        Sleep 500
      ${Next}
      ${IfNot} ${FileExists} "$INSTDIR\*.*"
        ${ExitDo}
      ${EndIf}
      ${IfNot} ${Cmd} `MessageBox MB_RETRYCANCEL|MB_ICONEXCLAMATION "$(GameInUse)" /SD IDCANCEL IDRETRY`
        SetErrorLevel 4
        Abort
      ${EndIf}
    ${Loop}
    DetailPrint "$(DeletesGame)"
    ; The client may be a link to the folder of the player: the link is taken away, never what is behind it.
    StrCpy $R0 "$R9\client"
    Call un.IsLink
    ${If} $R1 = 1
      System::Call 'kernel32::RemoveDirectory(t R0) i .R2'
      Call un.IsLink
    ${EndIf}
    ${If} $R1 = 0
      ; rd takes any other link away without following it, and the read-only files of git too.
      nsExec::Exec '"$SYSDIR\cmd.exe" /d /c rd /s /q "$R9"'
      Pop $R2
    ${EndIf}
    ${If} ${FileExists} "$R9\*.*"
      SetErrorLevel 2
      MessageBox MB_OK|MB_ICONEXCLAMATION "$(GameLeft)" /SD IDOK
    ${EndIf}
    RMDir /r "${LAUNCHER_DATA}"
  ${Else}
    Delete "$INSTDIR\${EXE}"
    Delete "$INSTDIR\${REMOVER}"
  ${EndIf}
  ; The shortcuts and the line in "Apps" may be of another game folder by now.
  ReadRegStr $R0 HKCU "${REG_KEY}" "InstallLocation"
  ${If} $R0 == $INSTDIR
  ${OrIf} $R0 == ""
    Delete "${MENU_DIR}\${APP}.lnk"
    Delete "${DESKTOP_DIR}\${APP}.lnk"
    DeleteRegKey HKCU "${REG_KEY}"
  ${EndIf}
SectionEnd
