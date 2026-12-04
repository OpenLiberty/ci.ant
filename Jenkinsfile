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
                        values '8', '11', '17', '21', '25'
                    }
                    axis {
                        name 'PLATFORM'
                        values 'linux', 'windows'
                    }
                }
                when {
                    anyOf {
                        expression { return env.PLATFORM == 'linux' }
                        allOf {
                            expression { return env.PLATFORM == 'windows' }
                            expression { return params.RUN_WINDOWS }
                        }
                    }
                }
                agent {
                    label "${env.PLATFORM == 'linux' ? 'jenkins' : 'windows'}"
                }
                environment {
                    WLP_VERSION = '26.0.0_03'
                    WLP_LICENSE = 'L-CJVT-WW2FFS'
                }
                tools {
                    maven 'Maven 3.9.6'
                }
                stages {
                    stage('Checkout') {
                        steps {
                            checkout scm
                        }
                    }
                    stage('Set up JDK') {
                        steps {
                            script {
                                def jdkTool = env.PLATFORM == 'linux' ? "jdk${env.JAVA_VERSION}" : "windows-jdk${env.JAVA_VERSION}"
                                def jdkHome = tool name: jdkTool, type: 'jdk'
                                env.JAVA_HOME = jdkHome
                                env.PATH = "${jdkHome}/bin:${env.PATH}"
                            }
                        }
                    }
                    stage('Build and Test') {
                        steps {
                            script {
                                if (env.PLATFORM == 'linux') {
                                    sh 'chmod +x mvnw'
                                    sh "./mvnw -V verify -Ponline-its -Dinvoker.streamLogs=true -DwlpVersion=${env.WLP_VERSION} -DwlpLicense=${env.WLP_LICENSE} -e -ntp"
                                } else {
                                    bat ".\\mvnw.cmd -V verify -Pwindows-online-its -Dinvoker.streamLogs=true -DwlpVersion=${env.WLP_VERSION} -DwlpLicense=${env.WLP_LICENSE} -e -ntp"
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
