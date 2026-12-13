@echo off
setlocal
cd /d "%~dp0"
java -Xmx1024m -cp "build/classes;lib/*" ctrmap.CtrmapMainframe %*
if errorlevel 1 pause
