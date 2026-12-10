package uk.gov.defra.cdp.dynamicsgateway.configuration.tls;

import java.io.ByteArrayInputStream;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Base64;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import uk.gov.defra.cdp.dynamicsgateway.logging.LogFields;
import uk.gov.defra.cdp.dynamicsgateway.logging.NamedValuesText;

@Component
@Slf4j
public class CertificateLoader {

    private final String certificate;

    public CertificateLoader(@Value("${cdp.certificate}") String certificate) {
        this.certificate = certificate;
    }

    public X509Certificate loadCustomCertificate() {
        if (certificate == null || certificate.isEmpty()) {
            log.info("No custom certificates to load");
            return null;
        }

        byte[] certData = Base64.getDecoder().decode(certificate);

        CertificateFactory cf;
        try {
            cf = CertificateFactory.getInstance("X.509");
        } catch (CertificateException e) {
            log.error("Failed to get X.509 CertificateFactory", e);
            throw new IllegalStateException("Cannot initialize certificate factory", e);
        }

        try {
            ByteArrayInputStream certStream = new ByteArrayInputStream(certData);
            X509Certificate cert = (X509Certificate) cf.generateCertificate(certStream);
            LogFields.withTenantMessage(
                    log.atInfo(),
                    NamedValuesText.of("subject", cert.getSubjectX500Principal().getName()))
                .log("Successfully loaded certificate");
            return cert;
        } catch (CertificateException e) {
            log.error("Failed to parse the custom certificate; continuing without it", e);
            return null;
        }
    }
}
