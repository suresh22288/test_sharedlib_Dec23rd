#!/usr/bin/env groovy

// Import required classes at the top level (required for Jenkins shared libraries)
// Use Jakarta Mail API (not javax.mail) to match Jenkins Mailer plugin
import jakarta.mail.*
import jakarta.mail.internet.*
import jakarta.mail.Multipart
import jakarta.mail.internet.MimeBodyPart
import jakarta.mail.internet.MimeMultipart
import hudson.tasks.Mailer
import hudson.tasks.Mailer.DescriptorImpl as MailerDescriptor
import jenkins.model.Jenkins
import hudson.model.User

/**
 * Send email with CC functionality using Jenkins Email Extension Plugin
 * 
 * This shared library function extends the standard email functionality 
 * by adding support for CC (Carbon Copy) recipients.
 * 
 * @param config Map containing:
 *   - to: String - Email addresses of primary recipients (comma-separated)
 *   - cc: String - Email addresses of CC recipients (comma-separated)
 *   - subject: String - Email subject line
 *   - body: String - Email body content (supports HTML)
 *   - mimeType: String (optional) - Content type, default is 'text/html'
 *   - from: String (optional) - From address, defaults to Jenkins admin email
 *   - replyTo: String (optional) - Reply-To address
 *   - attachLog: Boolean (optional) - Whether to attach build log
 * 
 * Example usage:
 *   sendEmailWithCC(
 *       to: 'developer@example.com',
 *       cc: 'manager@example.com,team@example.com',
 *       subject: "Build ${env.JOB_NAME} - ${currentBuild.result}",
 *       body: "<h1>Build Status</h1><p>Build completed successfully</p>"
 *   )
 */
def call(Map config) {
    // Validate required parameters
    if (!config.to) {
        error "Parameter 'to' is required"
    }
    if (!config.subject) {
        error "Parameter 'subject' is required"
    }
    if (!config.body) {
        error "Parameter 'body' is required"
    }
    
    // Set default values
    def mimeType = config.mimeType ?: 'text/html'
    def attachLog = config.attachLog ?: false
    
    try {
        echo "📧 Sending email with TRUE CC support using JavaMail..."
        echo "🔍 DEBUG: Library Version: e43d546 (2024-12-22 - Manual Content-Type header fix)"
        echo "🔍 DEBUG: Using setText() + manual header to avoid DataContentHandler"
        echo "  To: ${config.to}"
        if (config.cc) {
            echo "  CC: ${config.cc}"
        }
        echo "  Subject: ${config.subject}"
        
        // Get Jenkins instance and mailer configuration
        def jenkins = Jenkins.getInstance()
        def mailerDescriptor = jenkins.getDescriptorByType(Mailer.DescriptorImpl.class)
        
        // Get SMTP configuration
        def smtpHost = mailerDescriptor.getSmtpServer()
        def smtpPort = mailerDescriptor.getSmtpPort() ?: "587"
        def useSsl = mailerDescriptor.getUseSsl()
        def useTls = mailerDescriptor.getUseTls()
        def charset = mailerDescriptor.getCharset() ?: "UTF-8"
        def adminAddress = mailerDescriptor.getAdminAddress()
        
        echo "  Using SMTP: ${smtpHost}:${smtpPort}"
        echo "  SSL: ${useSsl}, TLS: ${useTls}"
        
        // Create mail session properties with comprehensive SMTP configuration
        Properties props = new Properties()
        props.put("mail.smtp.host", smtpHost)
        props.put("mail.smtp.port", smtpPort)
        props.put("mail.transport.protocol", "smtp")
        
        // Configure SSL/TLS
        if (useSsl) {
            props.put("mail.smtp.ssl.enable", "true")
            props.put("mail.smtp.socketFactory.class", "javax.net.ssl.SSLSocketFactory")
            props.put("mail.smtp.socketFactory.port", smtpPort)
        } else if (useTls) {
            props.put("mail.smtp.starttls.enable", "true")
            props.put("mail.smtp.starttls.required", "true")
        }
        
        // Get authentication if configured
        def smtpAuth = mailerDescriptor.getSmtpAuthUserName()
        def smtpPassword = mailerDescriptor.getSmtpAuthPassword()
        
        echo "🔍 DEBUG: SMTP Auth configured: ${smtpAuth ? 'YES (user: ' + smtpAuth + ')' : 'NO'}"
        
        // Use Mailer's createSession() which handles authentication automatically
        // This avoids SecurityException from anonymous Authenticator class
        Session session = mailerDescriptor.createSession()
        echo "🔍 DEBUG: Using Mailer's configured session (handles auth automatically)"
        
        // Create message
        MimeMessage message = new MimeMessage(session)
        
        // Set From address
        def fromAddress = config.from ?: adminAddress
        if (fromAddress) {
            message.setFrom(new InternetAddress(fromAddress))
        }
        
        // Set Reply-To if provided
        if (config.replyTo) {
            message.setReplyTo(InternetAddress.parse(config.replyTo))
        }
        
        // Set TO recipients
        message.setRecipients(Message.RecipientType.TO, InternetAddress.parse(config.to))
        
        // Set CC recipients if provided - THIS IS TRUE CC!
        if (config.cc) {
            message.setRecipients(Message.RecipientType.CC, InternetAddress.parse(config.cc))
        }
        
        // Set subject
        message.setSubject(config.subject, charset)
        
        echo "🔍 DEBUG: About to set body content..."
        echo "🔍 DEBUG: mimeType = ${mimeType}"
        echo "🔍 DEBUG: charset = ${charset}"
        
        // ULTIMATE WORKAROUND for javax.activation.DataContentHandler ClassCastException
        // Manually set the raw headers and body to avoid any JavaMail content handling
        def contentType = mimeType.contains("html") ? "text/html" : "text/plain"
        
        // Set Content-Type header directly
        message.setHeader("Content-Type", "${contentType}; charset=${charset}")
        
        // Write raw content using saveChanges and direct stream manipulation
        // This bypasses all DataContentHandler mechanisms
        def baos = new ByteArrayOutputStream()
        def writer = new OutputStreamWriter(baos, charset)
        writer.write(config.body)
        writer.flush()
        writer.close()
        
        // Create a DataHandler with ByteArrayDataSource using Jakarta Mail API
        def byteArrayDataSource = new jakarta.mail.util.ByteArrayDataSource(baos.toByteArray(), "${contentType}; charset=${charset}")
        message.setDataHandler(new jakarta.activation.DataHandler(byteArrayDataSource))
        
        echo "🔍 DEBUG: Body content set using ByteArrayDataSource (Jakarta Mail)"
        
        // Set sent date
        message.setSentDate(new Date())
        
        echo "🔍 DEBUG: About to send email using Transport from Mailer's session..."
        echo "🔍 DEBUG: Message prepared with TO and CC recipients"
        
        // Get transport from session (which already has SMTP provider and auth configured)
        def transport = session.getTransport("smtp")
        echo "🔍 DEBUG: Got transport from Mailer session"
        
        try {
            // Connect - session already has authentication configured by Mailer
            if (smtpAuth) {
                // Convert password to plain text if it's a Secret, otherwise use as-is
                def plainPassword = smtpPassword?.hasProperty('getPlainText') ? smtpPassword.getPlainText() : smtpPassword
                transport.connect(smtpHost, smtpPort.toInteger(), smtpAuth, plainPassword)
            } else {
                transport.connect()
            }
            echo "🔍 DEBUG: Transport connected!"
            
            transport.sendMessage(message, message.getAllRecipients())
            echo "✅ Email sent successfully with TRUE CC!"
            echo "🔍 DEBUG: Email sent via Mailer's SMTP transport"
        } finally {
            transport.close()
        }
        echo "  📬 TO: ${config.to}"
        if (config.cc) {
            echo "  📋 CC: ${config.cc}"
        }
        
    } catch (Exception e) {
        echo "❌ Failed to send email!"
        echo "Error type: ${e.class.name}"
        echo "Error message: ${e.message}"
        echo ""
        echo "📋 Configuration used:"
        echo "  - To: ${config.to}"
        echo "  - CC: ${config.cc ?: '(none)'}"
        echo "  - Subject: ${config.subject}"
        echo "  - MIME Type: ${mimeType}"
        echo ""
        echo "💡 Troubleshooting tips:"
        echo "  1. Approve script signatures in Jenkins:"
        echo "     - Go to: Manage Jenkins → In-process Script Approval"
        echo "     - Approve: staticMethod jenkins.model.Jenkins getInstance"
        echo "     - Approve: method javax.mail.internet.MimeMessage setRecipients"
        echo "     - Approve: method javax.mail.Transport send"
        echo "  2. Check SMTP configuration in Jenkins"
        echo "  3. Verify email addresses are valid"
        echo "  4. Check Jenkins logs for more details"
        echo ""
        throw new Exception("Failed to send email: ${e.message}", e)
    }
}

/**
 * Helper method to send simple email with CC
 * Simplified version with fewer parameters
 */
def simple(String to, String cc, String subject, String body) {
    call(
        to: to,
        cc: cc,
        subject: subject,
        body: body
    )
}

/**
 * Send build notification email with CC
 * Includes standard build information
 */
def buildNotification(Map config) {
    def buildStatus = currentBuild.result ?: 'SUCCESS'
    def buildColor = buildStatus == 'SUCCESS' ? 'green' : 'red'
    
    def defaultBody = """
        <html>
        <body>
            <h2 style="color: ${buildColor}">Build ${buildStatus}</h2>
            <table border="1" cellpadding="5" cellspacing="0">
                <tr>
                    <td><b>Job Name:</b></td>
                    <td>${env.JOB_NAME}</td>
                </tr>
                <tr>
                    <td><b>Build Number:</b></td>
                    <td>${env.BUILD_NUMBER}</td>
                </tr>
                <tr>
                    <td><b>Build Status:</b></td>
                    <td style="color: ${buildColor}"><b>${buildStatus}</b></td>
                </tr>
                <tr>
                    <td><b>Build URL:</b></td>
                    <td><a href="${env.BUILD_URL}">${env.BUILD_URL}</a></td>
                </tr>
                <tr>
                    <td><b>Duration:</b></td>
                    <td>${currentBuild.durationString?.replace(' and counting', '')}</td>
                </tr>
            </table>
            ${config.additionalInfo ?: ''}
        </body>
        </html>
    """
    
    call(
        to: config.to,
        cc: config.cc,
        subject: config.subject ?: "Build ${buildStatus}: ${env.JOB_NAME} #${env.BUILD_NUMBER}",
        body: config.body ?: defaultBody,
        mimeType: config.mimeType ?: 'text/html'
    )
}
