@REM ===========================================================================
@REM mvnw.cmd — Maven Wrapper for Windows
@REM
@REM Finds the Maven 3.9 installation cached by the Maven wrapper in
@REM %USERPROFILE%\.m2\wrapper\dists and delegates all arguments to it.
@REM
@REM Usage (run from project root in PowerShell or CMD):
@REM   .\mvnw compile
@REM   .\mvnw exec:java -Dexec.mainClass=com.epsilon.dba.GenerateData
@REM   .\mvnw exec:java -Dexec.mainClass=com.epsilon.dba.ValidateData
@REM   .\mvnw exec:java -Dexec.mainClass=com.epsilon.dba.PerformanceMonitor
@REM   .\mvnw exec:java -Dexec.mainClass=com.epsilon.dba.QueryBenchmark
@REM   .\mvnw exec:java -Dexec.mainClass=com.epsilon.dba.Backup
@REM   .\mvnw exec:java -Dexec.mainClass=com.epsilon.dba.Restore "-Dexec.args=backups\file.dump --confirm"
@REM   .\mvnw test
@REM ===========================================================================

@ECHO OFF
SETLOCAL

SET "WRAPPER_BASE=%USERPROFILE%\.m2\wrapper\dists"
SET "MVN_CMD="

@REM Search for mvn.cmd inside any apache-maven-3.9.x directory
FOR /D %%G IN ("%WRAPPER_BASE%\apache-maven-3.9*") DO (
    FOR /D %%H IN ("%%G\*") DO (
        FOR /D %%I IN ("%%H\apache-maven-*") DO (
            IF EXIST "%%I\bin\mvn.cmd" (
                SET "MVN_CMD=%%I\bin\mvn.cmd"
                GOTO :found
            )
        )
    )
)

@REM Maven not found in wrapper cache — try Maven 3.6 as fallback
FOR /D %%G IN ("%WRAPPER_BASE%\apache-maven-3*") DO (
    FOR /D %%H IN ("%%G\*") DO (
        FOR /D %%I IN ("%%H\apache-maven-*") DO (
            IF EXIST "%%I\bin\mvn.cmd" (
                SET "MVN_CMD=%%I\bin\mvn.cmd"
                GOTO :found
            )
        )
    )
)

ECHO.
ECHO ERROR: Maven not found in %WRAPPER_BASE%
ECHO.
ECHO To fix this, install Maven one of these ways:
ECHO   Option A - Add to PATH:
ECHO     Download Maven from https://maven.apache.org/download.cgi
ECHO     Extract and add bin/ to your PATH environment variable
ECHO.
ECHO   Option B - Use any existing project with Maven wrapper:
ECHO     Run: mvn -N wrapper:wrapper  (if mvn is temporarily available)
ECHO.
ECHO   Option C - Run directly with the full path:
ECHO     ^& "C:\path\to\apache-maven\bin\mvn.cmd" compile
ECHO.
EXIT /B 1

:found
ECHO [mvnw] Using Maven: %MVN_CMD%
CALL "%MVN_CMD%" %*
EXIT /B %ERRORLEVEL%

ENDLOCAL
