// PR verification for ci.ant. The same steps run in four parallel "cells", one per platform and Java version:
//   Linux / Java 8, Linux / Java 25, Windows / Java 8, Windows / Java 25
// The build fails if any cell fails. Every stage name below starts with its cell name, so it is clear which
// cell a stage belongs to even in views that list stages without their parent.
pipeline {
    agent none
    options {
        timeout(time: 120, unit: 'MINUTES')
        disableConcurrentBuilds()
    }
    environment {
        WLP_VERSION = '26.0.0_09'
        WLP_LICENSE = 'L-MXXB-HZMMDK'
        LT_ARTIFACTORY_USERNAME = credentials('wasdev.artifactory.username')
        LT_ARTIFACTORY_PASSWORD = credentials('wasdev.artifactory.password')
    }
    stages {
        stage('PR Verification') {
            steps {
                script {
                    def cells = [:]
                    // Oldest and latest supported LTS releases, on each platform.
                    for (platform in ['linux', 'windows']) {
                        for (javaVersion in ['8', '25']) {
                            // Copy the loop variables so each closure keeps its own values.
                            def p = platform
                            def j = javaVersion
                            cells[cellName(p, j)] = { runCell(p, j) }
                        }
                    }
                    parallel cells
                }
            }
        }
    }
}

// Display name of a cell, e.g. "Windows / Java 25". Used for the branch, stage names, step labels and test checks.
def cellName(String platform, String javaVersion) {
    return "${platform == 'windows' ? 'Windows' : 'Linux'} / Java ${javaVersion}"
}

// Runs all stages of one cell on its own agent and workspace.
def runCell(String platform, String javaVersion) {
    def name = cellName(platform, javaVersion)
    def agentLabel = platform == 'windows' ? 'common-components-windows' : ''
    // Own workspace per cell. Cells that share an agent would otherwise get an '@2' suffix on the path.
    def workspace = "ci-ant-${env.JOB_BASE_NAME}-${platform}-java${javaVersion}"

    node(agentLabel) {
        ws(workspace) {
            def succeeded = false
            try {
                stage("${name}: Checkout source") {
                    checkout scm
                }

                // The JDK path is kept in a local variable. Cells run in parallel, so it must not be stored in env.
                def javaHome = ''
                stage("${name}: Set up JDK") {
                    def jdkTool = platform == 'linux' ? "jdk${javaVersion}" : "windows-jdk${javaVersion}"
                    def jdkRoot = tool name: jdkTool, type: 'jdk'
                    javaHome = findJdkHome(name, jdkRoot)
                    withJdk(javaHome) {
                        runShell("[${name}] Print java -version", 'java -version')
                    }
                }

                // 'mvnw verify' compiles the sources, runs the unit tests (surefire), and then runs the
                // integration tests (invoker) against a downloaded Liberty install.
                stage("${name}: Build, unit tests and integration tests") {
                    def itProfile = platform == 'windows' ? 'windows-online-its' : 'online-its'
                    def mvnArgs = "-P${itProfile} -Dinvoker.streamLogs=true -DwlpVersion=${env.WLP_VERSION} -DwlpLicense=${env.WLP_LICENSE} -e -ntp"
                    def stepLabel = "[${name}] Build, unit tests and integration tests (mvnw verify -P${itProfile})"
                    withJdk(javaHome) {
                        withArtifactory {
                            if (isUnix()) {
                                sh(label: "[${name}] Make mvnw executable", script: 'chmod +x mvnw')
                                sh(label: stepLabel,
                                   script: "./mvnw -V verify -s \"\$LT_ARTIFACTORY_SETTINGS_FILE\" ${mvnArgs}")
                            } else {
                                bat(label: stepLabel,
                                    script: ".\\mvnw.cmd -V verify -s \"%LT_ARTIFACTORY_SETTINGS_FILE%\" ${mvnArgs}")
                            }
                        }
                    }
                }
                succeeded = true
            } finally {
                // Test results are only published when the cell fails.
                if (!succeeded) {
                    publishTestResults(platform, javaVersion, name)
                }
            }
        }
    }
}

// Renames the surefire/failsafe reports with the cell name so the four cells do not overwrite each other's
// results, then publishes them to Jenkins under a check named after the cell.
def publishTestResults(String platform, String javaVersion, String name) {
    def suffix = "${platform}-java${javaVersion}"
    if (isUnix()) {
        sh "find . -name 'TEST-*.xml' -path '*/surefire-reports/*' | while read f; do mv \"\$f\" \"\${f%.xml}-${suffix}.xml\"; done || true"
        sh "find . -name 'TEST-*.xml' -path '*/failsafe-reports/*' | while read f; do mv \"\$f\" \"\${f%.xml}-${suffix}.xml\"; done || true"
    } else {
        // bat steps run as a batch file, so the for variable needs %% (a single % only works interactively)
        bat "for /r . %%f in (TEST-*.xml) do ren \"%%f\" \"%%~nf-${suffix}.xml\""
    }
    junit allowEmptyResults: true,
          testResults: "**/surefire-reports/TEST-*-${suffix}.xml, **/failsafe-reports/TEST-*-${suffix}.xml",
          checksName: name
}

// Runs the body with the given JDK as JAVA_HOME and its bin directory on the PATH.
def withJdk(String javaHome, Closure body) {
    def binSep = isUnix() ? '/' : '\\'
    withEnv(["JAVA_HOME=${javaHome}", "PATH+JDK=${javaHome}${binSep}bin"]) {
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
// LT_ARTIFACTORY_SETTINGS_FILE (credentials come from the pipeline environment block).
def withArtifactory(Closure body) {
    configFileProvider([
        configFile(fileId: 'liberty.tools.artifactory.settings.xml', variable: 'LT_ARTIFACTORY_SETTINGS_FILE')
    ]) {
        body()
    }
}
