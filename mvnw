#!/bin/sh
# Maven Start Up Batch script (POSIX)
set -e
MAVEN_PROJECTBASEDIR=$(cd "$(dirname "$0")" && pwd)
WRAPPER_JAR="$MAVEN_PROJECTBASEDIR/.mvn/wrapper/maven-wrapper.jar"
WRAPPER_LAUNCHER=org.apache.maven.wrapper.MavenWrapperMain

if [ -z "$JAVA_HOME" ]; then
  echo "Error: JAVA_HOME is not defined. Please set JAVA_HOME." >&2
  exit 1
fi
JAVA_EXE="$JAVA_HOME/bin/java"
exec "$JAVA_EXE" -cp "$WRAPPER_JAR" $WRAPPER_LAUNCHER "$@"
