// Shared build logic for the ci.ant PR checks. Each jenkins/Jenkinsfile.<platform>.java<version> is a thin
// wrapper that checks out the repository and calls run() below for its own platform and Java version.

// Posts a per-combination commit status. account/repo/credentialsId/sha are intentionally
// omitted so the step infers them from the job's GitHub branch source (the same credentials
// used for the SCM checkout). A notification problem must never fail the build.
def notifyGithub(String context, String status, String description) {
    try {
        githubNotify(
            context: context,
            status: status,
            description: description
        )
    } catch (Throwable e) {
        echo "WARNING: could not post GitHub status '${context}' (${status}): ${e.message}"
    }
}

// Runs the body with the Liberty Tools Artifactory mirror configured for Maven.
// Credentials are exposed as env vars read by the mirror's settings.xml, and the settings
// file path is exposed as LT_ARTIFACTORY_SETTINGS_FILE for use with -s.
def withArtifactory(Closure body) {
    withCredentials([
        string(credentialsId: 'wasdev.artifactory.username', variable: 'LT_ARTIFACTORY_USERNAME'),
        string(credentialsId: 'wasdev.artifactory.password', variable: 'LT_ARTIFACTORY_PASSWORD')
    ]) {
        configFileProvider([
            configFile(fileId: 'liberty.tools.artifactory.settings.xml', variable: 'LT_ARTIFACTORY_SETTINGS_FILE')
        ]) {
            body()
        }
    }
}

// Returns the directory containing bin/java (or bin\java.exe) below the JDK tool root. The Semeru
// archives unpack into a versioned subfolder, so the tool root itself is not the JAVA_HOME.
// Falls back to the tool root when nothing is found.
def findJdkHome(String jdkRoot) {
    def found
    if (isUnix()) {
        found = sh(label: 'Locate JDK home',
                   script: "find ${jdkRoot} -maxdepth 2 -name 'java' -path '*/bin/java' | head -1 | sed 's|/bin/java||'",
                   returnStdout: true).trim()
    } else {
        found = bat(label: 'Locate JDK home',
                    script: "@powershell -NoProfile -Command \"Get-ChildItem -Path '${jdkRoot}' -Recurse -Depth 2 -Filter java.exe | Where-Object { \$_.Directory.Name -eq 'bin' } | Select-Object -First 1 | ForEach-Object { \$_.Directory.Parent.FullName }\"",
                    returnStdout: true).trim()
    }
    return found ?: jdkRoot
}

// The workspace must already contain the checked-out repository when this is called.
// config.platform: 'linux' or 'windows'. config.javaVersion: '8' or '25'.
def run(Map config) {

    def cfg = readYaml(file: 'jenkins/ci-config.yaml')

    def cell = "${config.platform == 'windows' ? 'Windows' : 'Linux'} / Java ${config.javaVersion}"
    def statusContext = "ci.ant/${config.platform}-java${config.javaVersion}"
    def finalStatus = 'SUCCESS'

    notifyGithub(statusContext, 'PENDING', 'Build started')

    timeout(time: 120, unit: 'MINUTES') {
        try {

            def javaHome

            stage('Set up JDK') {
                def jdkTool = config.platform == 'windows' ? "windows-jdk${config.javaVersion}" : "jdk${config.javaVersion}"
                javaHome = findJdkHome(tool(type: 'jdk', name: jdkTool))
                echo "Running ${cell} with JAVA_HOME=${javaHome}"

                withEnv(["JAVA_HOME=${javaHome}", "PATH+JDK=${javaHome}${isUnix() ? '/' : '\\'}bin"]) {
                    if (isUnix()) {
                        sh(label: "[${cell}] Print java -version", script: 'java -version')
                    } else {
                        bat(label: "[${cell}] Print java -version", script: 'java -version')
                    }
                }
            }

            // 'mvnw verify' compiles the sources, runs the unit tests (surefire), and then runs the
            // integration tests (invoker) against a downloaded Liberty install.
            stage('Build, unit tests and integration tests') {

                def itProfile = config.platform == 'windows' ? 'windows-online-its' : 'online-its'
                def mvnArgs = "-P${itProfile} -Dinvoker.streamLogs=true " +
                              "-DwlpVersion=${cfg.wlpVersion} -DwlpLicense=${cfg.wlpLicense} -e -ntp"
                def stepLabel = "[${cell}] Build, unit tests and integration tests (mvnw verify -P${itProfile})"

                // The Maven wrapper unpacks Maven into $MAVEN_USER_HOME/wrapper/dists. Jobs running
                // concurrently on one agent would otherwise share ~/.m2/wrapper and corrupt each
                // other's install, so give every job its own wrapper home.
                def wrapperHome = "${env.WORKSPACE}/.mvn-user-home"

                withEnv([
                    "JAVA_HOME=${javaHome}",
                    "PATH+JDK=${javaHome}${isUnix() ? '/' : '\\'}bin",
                    "MAVEN_USER_HOME=${wrapperHome}"
                ]) {
                    withArtifactory {
                        if (isUnix()) {
                            sh(label: "[${cell}] Make mvnw executable", script: 'chmod +x mvnw')
                            sh(label: stepLabel,
                               script: "./mvnw -V verify -s \"\$LT_ARTIFACTORY_SETTINGS_FILE\" ${mvnArgs}")
                        } else {
                            bat(label: stepLabel,
                                script: ".\\mvnw.cmd -V verify -s \"%LT_ARTIFACTORY_SETTINGS_FILE%\" ${mvnArgs}")
                        }
                    }
                }
            }
        } catch (org.jenkinsci.plugins.workflow.steps.FlowInterruptedException e) {
            finalStatus = 'ERROR'
            throw e
        } catch (Throwable e) {
            finalStatus = 'FAILURE'
            throw e
        } finally {

            // Reporting/archiving problems must never skip the final commit status below,
            // otherwise the per-combination context stays PENDING on the PR.
            try {
                // The nested ITs can leave zero-byte TEST-*.xml files behind; the junit step reports
                // each one as a failed test named "[empty]".
                def reports = findFiles(glob: '**/surefire-reports/TEST-*.xml,**/failsafe-reports/TEST-*.xml')
                for (report in reports) {
                    if (report.length == 0) {
                        if (isUnix()) {
                            sh "rm -f '${report.path}'"
                        } else {
                            bat "del /q \"${report.path.replace('/', '\\')}\""
                        }
                    }
                }

                // Maven already fails the build on a real test failure, so the report step must
                // not also downgrade a green build to UNSTABLE.
                junit(
                    allowEmptyResults: true,
                    skipMarkingBuildUnstable: true,
                    checksName: cell,
                    testResults: '**/surefire-reports/TEST-*.xml, **/failsafe-reports/TEST-*.xml'
                )
            } catch (Throwable e) {
                echo "WARNING: could not record test results: ${e.message}"
            }

            // Only archive logs when the build did not succeed: they are only needed to debug a failure.
            if (finalStatus != 'SUCCESS') {
                try {
                    archiveArtifacts(
                        allowEmptyArchive: true,
                        followSymlinks: false,
                        artifacts: '**/target/it/**/build.log, **/target/it/**/logFile*.txt, **/failsafe-reports/**'
                    )
                } catch (Throwable e) {
                    echo "WARNING: could not archive artifacts: ${e.message}"
                }
            }

            // UNSTABLE is not a failure of the build itself (Maven passed), so it must not
            // turn the GitHub status red; only FAILURE/ABORTED/NOT_BUILT do.
            if (finalStatus == 'SUCCESS' && !(currentBuild.currentResult in ['SUCCESS', 'UNSTABLE'])) {
                finalStatus = 'FAILURE'
            }

            notifyGithub(
                statusContext,
                finalStatus,
                finalStatus == 'SUCCESS' ? 'Build succeeded' : "Build ${finalStatus.toLowerCase()}"
            )
        }
    }
}

return this
