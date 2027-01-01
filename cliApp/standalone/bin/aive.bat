@echo off
rem The bundled Java runs the bundled jars: nothing on PATH is used.
"%~dp0..\runtime\bin\java.exe" -cp "%~dp0..\lib\*" com.hereliesaz.geministrator.cli.MainKt %*
