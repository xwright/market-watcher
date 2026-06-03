#!/usr/bin/env sh
# Gradle startup script for UN*X
APP_HOME=$(dirname "$0")
JAVA_HOME="F:/env/Microsoft/jdk-21.0.8.9-hotspot"
export JAVA_HOME
exec "$JAVA_HOME/bin/java" \
  -Xmx1536m -Xms256m \
  -XX:MaxMetaspaceSize=512m \
  -Dfile.encoding=UTF-8 \
  -classpath "$APP_HOME/gradle/wrapper/gradle-wrapper.jar" \
  org.gradle.wrapper.GradleWrapperMain "$@"
