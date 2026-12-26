@echo off
title Buz - Java Runner
cd /d "%~dp0"
where java >nul 2>nul
if errorlevel 1 (
  echo Java was not found. Install a JDK, then run this file again.
  pause
  exit /b 1
)
java -Xmx128m -XX:+UseSerialGC Server.java
if errorlevel 1 pause
