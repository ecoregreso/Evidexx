#!/bin/sh
# Portable launcher for the checked-in Gradle wrapper.
EVIDDEX_ROOT=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
exec "${JAVA_HOME:+$JAVA_HOME/bin/}java" -classpath "$EVIDDEX_ROOT/gradle/wrapper/gradle-wrapper.jar" org.gradle.wrapper.GradleWrapperMain "$@"
