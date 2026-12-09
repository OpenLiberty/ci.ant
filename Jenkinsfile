pipeline {
    agent none
    parameters {
        booleanParam(name: 'RUN_WINDOWS',
                     defaultValue: false,
                     description: 'Run Windows build and tests')
    }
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
                when {
                    beforeAgent true
                    anyOf {
                        expression { return env.PLATFORM == 'linux' }
                        allOf {
                            expression { return env.PLATFORM == 'windows' }
                            expression { return params.RUN_WINDOWS }
                        }
                    }
                }
                agent {
                    label "${env.PLATFORM == 'windows' ? 'windows' : ''}"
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
                                def jdkHome = sh(label: "[${cell}] Locate JDK home", script: "find ${jdkRoot} -maxdepth 2 -name 'java' -path '*/bin/java' | head -1 | sed 's|/bin/java||'", returnStdout: true).trim()
                                if (!jdkHome) jdkHome = jdkRoot
                                withEnv(["JAVA_HOME=${jdkHome}", "PATH+JDK=${jdkHome}/bin"]) {
                                    sh(label: "[${cell}] java -version", script: 'java -version')
                                    sh(label: "[${cell}] chmod +x mvnw", script: 'chmod +x mvnw')
                                    def itProfile = env.PLATFORM == 'windows' ? 'windows-online-its' : 'online-its'
                                    withArtifactory {
                                        sh(label: "[${cell}] mvnw verify -P${itProfile} (running...)",
                                           script: "./mvnw -V verify -s \"\$LT_ARTIFACTORY_SETTINGS_FILE\" -P${itProfile} -Dinvoker.streamLogs=true -DwlpVersion=${env.WLP_VERSION} -DwlpLicense=${env.WLP_LICENSE} -e -ntp")
                                    }
                                }
                            }
                        }
                        post {
                            always {
                                script {
                                    if (env.PLATFORM == 'linux') {
                                        sh "find . -name 'TEST-*.xml' -path '*/surefire-reports/*' | while read f; do mv \"\$f\" \"\${f%.xml}-linux-java${env.JAVA_VERSION}.xml\"; done || true"
                                        sh "find . -name 'TEST-*.xml' -path '*/failsafe-reports/*' | while read f; do mv \"\$f\" \"\${f%.xml}-linux-java${env.JAVA_VERSION}.xml\"; done || true"
                                        junit allowEmptyResults: true,
                                              testResults: "**/surefire-reports/TEST-*-linux-java${env.JAVA_VERSION}.xml, **/failsafe-reports/TEST-*-linux-java${env.JAVA_VERSION}.xml",
                                              checksName: "Linux / Java ${env.JAVA_VERSION}"
                                    } else {
                                        bat "for /r . %f in (TEST-*.xml) do ren \"%f\" \"%~nf-windows-java${env.JAVA_VERSION}.xml\""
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

// Runs the body with the Liberty Tools Artifactory mirror settings.xml available as
// LT_ARTIFACTORY_SETTINGS_FILE (credentials come from the matrix environment block).
def withArtifactory(Closure body) {
    configFileProvider([
        configFile(fileId: 'liberty.tools.artifactory.settings.xml', variable: 'LT_ARTIFACTORY_SETTINGS_FILE')
    ]) {
        body()
    }
}
