pipeline {
    agent none
    options {
        timeout(time: 120, unit: 'MINUTES')
        disableConcurrentBuilds()
    }
    stages {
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
                    stage('Checkout') {
                        steps {
                            checkout scm
                        }
                    }
                    stage('Build and Test') {
                        steps {
                            script {
                                def cell = "${env.PLATFORM} / Java ${env.JAVA_VERSION}"
                                def jdkTool = env.PLATFORM == 'linux' ? "jdk${env.JAVA_VERSION}" : "windows-jdk${env.JAVA_VERSION}"
                                def jdkRoot = tool name: jdkTool, type: 'jdk'
                                def jdkHome = findJdkHome(cell, jdkRoot)
                                def binSep = isUnix() ? '/' : '\\'
                                withEnv(["JAVA_HOME=${jdkHome}", "PATH+JDK=${jdkHome}${binSep}bin"]) {
                                    runShell("[${cell}] java -version", 'java -version')
                                    if (isUnix()) {
                                        sh(label: "[${cell}] chmod +x mvnw", script: 'chmod +x mvnw')
                                    }
                                    def itProfile = env.PLATFORM == 'windows' ? 'windows-online-its' : 'online-its'
                                    def mvnArgs = "-P${itProfile} -Dinvoker.streamLogs=true -DwlpVersion=${env.WLP_VERSION} -DwlpLicense=${env.WLP_LICENSE} -e -ntp"
                                    withArtifactory {
                                        if (isUnix()) {
                                            sh(label: "[${cell}] mvnw verify -P${itProfile} (running...)",
                                               script: "./mvnw -V verify -s \"\$LT_ARTIFACTORY_SETTINGS_FILE\" ${mvnArgs}")
                                        } else {
                                            bat(label: "[${cell}] mvnw verify -P${itProfile} (running...)",
                                                script: ".\\mvnw.cmd -V verify -s \"%LT_ARTIFACTORY_SETTINGS_FILE%\" ${mvnArgs}")
                                        }
                                    }
                                }
                            }
                        }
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
