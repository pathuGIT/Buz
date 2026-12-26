# Buz

A light Java editor and runner for Windows. It opens in your browser and runs on your own
computer, so you can practise and test Java without a heavy IDE.

**[Download the latest Buz-Setup.exe](https://github.com/pathuGIT/Buz/releases/latest)**

## Features

- VS Code-style editor (Monaco) with a starter Java class
- Run with `Ctrl+Enter`, stop endless loops, and type input for your program
- Autocomplete, and red underlines for errors
- Add missing imports with `Alt+Enter`
- Generate constructors, getters and setters from the right-click menu
- Open and save real `.java` files
- Console at the top, bottom or right
- A blue dot on the logo when a new version is available
- Works offline (only the update check uses the internet)

## Install

Needs 64-bit Windows 10 or 11. Java is included.

1. Download `Buz-Setup.exe` from the [releases page](https://github.com/pathuGIT/Buz/releases/latest).
2. Double-click it and follow the steps.
3. Open **Buz** from the Start menu.

The installer is not signed yet. If Windows says "Windows protected your PC", click **More info**,
then **Run anyway**. Only do this for a file downloaded from this repository.

While Buz is running it has an icon near the clock. Right-click it and choose **Quit Buz** to
close it. To uninstall, use Windows **Settings > Apps**.

## How to use

| Do this | How |
|---|---|
| Run code | `Ctrl+Enter` or **Run** |
| Stop a program | **Stop** |
| Give input to a program | Type in the box under the console, press Enter |
| New, open, save | Click the logo at the top left, or use `Ctrl+O`, `Ctrl+S`, `Ctrl+Shift+S` |
| Autocomplete | Appears as you type and after a dot, or press `Ctrl+Space` |
| Fix a missing import | Click the red underlined name, press `Alt+Enter` |
| Make getters, setters or a constructor | Right-click inside the class. Select field lines first to use only those |
| Code shortcuts | Type `sout`, `psvm`, `fori` or `scan`, then press Tab |
| Move or hide the console | Click the panel icon at the top right. Drag the divider to resize |
| Get a new version | Click the logo, then **Update** |

Your code is also kept in the browser, so it is still there after a refresh.

## Limits

- One Java file at a time (it can hold several classes)
- Standard Java library only, no external jars
- No debugger
- A program may use up to 512 MB of memory and print up to 1 MB

## Safety

Buz accepts connections only from your own computer, and only from a page that knows a secret
key stored in your user folder. Code you run in Buz has the same access to your computer as any
other program, so only run code you trust.

## Run from the source

Needs a JDK (tested with Java 24 and 25). Double-click `start.bat`, and keep the window open
while you work.

## Build the installer

Needs JDK 25 and [Inno Setup](https://jrsoftware.org/isinfo.php).

```powershell
powershell -ExecutionPolicy Bypass -File installer\build.ps1 -Jdk "C:\path\to\jdk-25"
```

The result is `dist\Buz-Setup.exe`. Set the version number in `release.properties`.

## Licence

[MIT](LICENSE). Buz includes the [Monaco editor](https://github.com/microsoft/monaco-editor)
([MIT](web/vendor/MONACO-LICENSE.txt)). The installer also includes an OpenJDK runtime from
[Eclipse Temurin](https://adoptium.net), under GPLv2 with the Classpath Exception.

[Code signing policy](CODE_SIGNING_POLICY.md)
