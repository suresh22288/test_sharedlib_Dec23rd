@Library('email-cc-library-trusted@main') _

pipeline {
    agent any
    stages {
        stage('Build') {
            steps { echo 'Building...' }
        }
    }
    post {
        always {
            script {
                sendEmailWithCC(
                    to: 'suresh22288@gmail.com',
                    cc: 'mailtosureshk8s@gmail.com',
                    subject: 'cc_mail_test_subj',
                    body: '<h1>Success!</h1>'
                )
            }
        }
    }
}