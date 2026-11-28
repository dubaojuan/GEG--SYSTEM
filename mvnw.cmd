@REM Maven Start Up Batch script
@echo off
setlocal

set MAVEN_PROJECTBASEDIR=%~dp0
if "%MAVEN_PROJECTBASEDIR:~-1%"=="\" set MAVEN_PROJECTBASEDIR=%MAVEN_PROJECTBASEDIR:~0,-1%

set WRAPPER_JAR="%MAVEN_PROJECTBASEDIR%\.mvn\wrapper\maven-wrapper.jar"
set WRAPPER_LAUNCHER=org.apache.maven.wrapper.MavenWrapperMain

if not defined JAVA_HOME (
  echo Error: JAVA_HOME is not defined. Please set JAVA_HOME to your JDK directory.
  exit /b 1
)

set JAVA_EXE=%JAVA_HOME%\bin\java.exe
if not exist "%JAVA_EXE%" (
  echo Error: JAVA_HOME is set to an invalid directory: %JAVA_HOME%
  exit /b 1
)

%JAVA_EXE% -cp %WRAPPER_JAR% %WRAPPER_LAUNCHER% %*
if errorlevel 1 exit /b 1
endlocal
