pipeline {
    agent none
    options {
        timeout(time: 120, unit: 'MINUTES')
        disableConcurrentBuilds()
    }
    stages {
        // One cell per PLATFORM x JAVA_VERSION combination (linux/windows x Java 8/25). Each cell runs the
        // stages below on its own agent, and the build fails if any cell fails.
        stage('PR Verification') {
            matrix {
                axes {
                    axis {
                        name 'JAVA_VERSION'
                        // Oldest and latest supported LTS releases
                        values '8', '25'
                    }
                    axis {
                        name 'PLATFORM'
                        values 'linux', 'windows'
                    }
                }
                agent {
                    node {
                        label "${env.PLATFORM == 'windows' ? 'common-components-windows' : ''}"
                        // Give each matrix cell its own workspace. Cells that share an agent otherwise get
                        // an '@2' suffix, and a '@' in the path breaks the JSP compile in CompileJSPsTest.
                        customWorkspace "ci-ant-${env.JOB_BASE_NAME}-${env.PLATFORM}-java${env.JAVA_VERSION}"
                    }
                }
                environment {
                    WLP_VERSION = '26.0.0_03'
                    WLP_LICENSE = 'L-CJVT-WW2FFS'
                    LT_ARTIFACTORY_USERNAME = credentials('wasdev.artifactory.username')
                    LT_ARTIFACTORY_PASSWORD = credentials('wasdev.artifactory.password')
                }
                stages {
                    stage('Checkout source') {
                        steps {
                            checkout scm
                        }
                    }
                    // Resolves the JDK for this cell, stores it in JAVA_HOME for the later stages and prints its version.
                    stage('Set up JDK') {
                        steps {
                            script {
                                def cell = cellName()
                                def jdkTool = env.PLATFORM == 'linux' ? "jdk${env.JAVA_VERSION}" : "windows-jdk${env.JAVA_VERSION}"
                                def jdkRoot = tool name: jdkTool, type: 'jdk'
                                env.JAVA_HOME = findJdkHome(cell, jdkRoot)
                                withJdk {
                                    runShell("[${cell}] Print java -version", 'java -version')
                                }
                            }
                        }
                    }
                    // 'mvnw verify' compiles the sources, runs the unit tests (surefire), and then runs the
                    // integration tests (invoker) against a downloaded Liberty install.
                    stage('Build, unit tests and integration tests') {
                        steps {
                            script {
                                def cell = cellName()
                                if (isUnix()) {
                                    sh(label: "[${cell}] Make mvnw executable", script: 'chmod +x mvnw')
                                }
                                def itProfile = env.PLATFORM == 'windows' ? 'windows-online-its' : 'online-its'
                                def mvnArgs = "-P${itProfile} -Dinvoker.streamLogs=true -DwlpVersion=${env.WLP_VERSION} -DwlpLicense=${env.WLP_LICENSE} -e -ntp"
                                withJdk {
                                    withArtifactory {
                                        if (isUnix()) {
                                            sh(label: "[${cell}] Build, unit tests and integration tests (mvnw verify -P${itProfile})",
                                               script: "./mvnw -V verify -s \"\$LT_ARTIFACTORY_SETTINGS_FILE\" ${mvnArgs}")
                                        } else {
                                            bat(label: "[${cell}] Build, unit tests and integration tests (mvnw verify -P${itProfile})",
                                                script: ".\\mvnw.cmd -V verify -s \"%LT_ARTIFACTORY_SETTINGS_FILE%\" ${mvnArgs}")
                                        }
                                    }
                                }
                            }
                        }
                        // Test results are only published when the build fails. Each report is renamed with the
                        // cell name first so the four cells do not overwrite each other's results in Jenkins.
                        post {
                            unsuccessful {
                                script {
                                    if (env.PLATFORM == 'linux') {
                                        sh "find . -name 'TEST-*.xml' -path '*/surefire-reports/*' | while read f; do mv \"\$f\" \"\${f%.xml}-linux-java${env.JAVA_VERSION}.xml\"; done || true"
                                        sh "find . -name 'TEST-*.xml' -path '*/failsafe-reports/*' | while read f; do mv \"\$f\" \"\${f%.xml}-linux-java${env.JAVA_VERSION}.xml\"; done || true"
                                        junit allowEmptyResults: true,
                                              testResults: "**/surefire-reports/TEST-*-linux-java${env.JAVA_VERSION}.xml, **/failsafe-reports/TEST-*-linux-java${env.JAVA_VERSION}.xml",
                                              checksName: "Linux / Java ${env.JAVA_VERSION}"
                                    } else {
                                        // bat steps run as a batch file, so the for variable needs %% (a single % only works interactively)
                                        bat "for /r . %%f in (TEST-*.xml) do ren \"%%f\" \"%%~nf-windows-java${env.JAVA_VERSION}.xml\""
                                        junit allowEmptyResults: true,
                                              testResults: "**/surefire-reports/TEST-*-windows-java${env.JAVA_VERSION}.xml, **/failsafe-reports/TEST-*-windows-java${env.JAVA_VERSION}.xml",
                                              checksName: "Windows / Java ${env.JAVA_VERSION}"
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// Human-readable name of the current matrix cell, e.g. "windows / Java 25". Used in step labels.
def cellName() {
    return "${env.PLATFORM} / Java ${env.JAVA_VERSION}"
}

// Runs the body with JAVA_HOME (set by the 'Set up JDK' stage) and its bin directory on the PATH.
def withJdk(Closure body) {
    def binSep = isUnix() ? '/' : '\\'
    withEnv(["JAVA_HOME=${env.JAVA_HOME}", "PATH+JDK=${env.JAVA_HOME}${binSep}bin"]) {
        body()
    }
}

// Runs a command with the shell of the agent OS (sh on Linux, bat on Windows).
def runShell(String label, String script) {
    if (isUnix()) {
        sh(label: label, script: script)
    } else {
        bat(label: label, script: script)
    }
}

// Returns the directory containing bin/java (or bin\java.exe) below the JDK tool root. The Semeru
// archives unpack into a versioned subfolder, so the tool root itself is not the JAVA_HOME.
// Falls back to the tool root when nothing is found.
def findJdkHome(String cell, String jdkRoot) {
    def found
    if (isUnix()) {
        found = sh(label: "[${cell}] Locate JDK home",
                   script: "find ${jdkRoot} -maxdepth 2 -name 'java' -path '*/bin/java' | head -1 | sed 's|/bin/java||'",
                   returnStdout: true).trim()
    } else {
        found = bat(label: "[${cell}] Locate JDK home",
                    script: "@powershell -NoProfile -Command \"Get-ChildItem -Path '${jdkRoot}' -Recurse -Depth 2 -Filter java.exe | Where-Object { \$_.Directory.Name -eq 'bin' } | Select-Object -First 1 | ForEach-Object { \$_.Directory.Parent.FullName }\"",
                    returnStdout: true).trim()
    }
    return found ?: jdkRoot
}

// Runs the body with the Liberty Tools Artifactory mirror settings.xml available as
// LT_ARTIFACTORY_SETTINGS_FILE (credentials come from the matrix environment block).
def withArtifactory(Closure body) {
    configFileProvider([
        configFile(fileId: 'liberty.tools.artifactory.settings.xml', variable: 'LT_ARTIFACTORY_SETTINGS_FILE')
    ]) {
        body()
    }
}
