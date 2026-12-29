package uk.gov.defra.cdp.dynamicsgateway.configuration;

import com.azure.core.amqp.ProxyAuthenticationType;
import com.azure.core.amqp.ProxyOptions;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URI;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.http.nio.netty.ProxyConfiguration;
import uk.gov.defra.cdp.dynamicsgateway.logging.ExceptionWithoutInput;
import uk.gov.defra.cdp.dynamicsgateway.logging.LogFields;
import uk.gov.defra.cdp.dynamicsgateway.logging.NamedValuesText;

/**
 * The outbound proxy named by {@code HTTP_PROXY} ({@code http://host:port}), for each client
 * builder to set on itself. With no {@code HTTP_PROXY}, connections are direct. An
 * {@code HTTP_PROXY} that is not {@code http://host:port} fails startup.
 */
@Component
@Slf4j
public class ProxyConfig {

    private static final String LOCALHOST = "localhost";
    private static final String IPV4_LOOPBACK = "127.0.0.1";

    private final InetSocketAddress proxyAddress;

    public ProxyConfig(@Value("${cdp.proxyUrl}") String proxyUrl) {
        if (proxyUrl == null || proxyUrl.isBlank()) {
            log.info("No HTTP_PROXY configured - using direct connections");
            proxyAddress = null;
            return;
        }
        proxyAddress = parse(proxyUrl);
        LogFields.withTenantMessage(
                log.atInfo(),
                NamedValuesText.of("host", proxyAddress.getHostString(), "port", proxyAddress.getPort()))
            .log("HTTP proxy configured");
    }

    /** The proxy for an AWS SDK {@code NettyNioAsyncHttpClient}, ignoring JVM properties and environment. */
    public ProxyConfiguration awsProxyConfiguration() {
        ProxyConfiguration.Builder builder = ProxyConfiguration.builder()
            .useSystemPropertyValues(false)
            .useEnvironmentVariableValues(false);
        if (proxyAddress != null) {
            builder.scheme("http").host(proxyAddress.getHostString()).port(proxyAddress.getPort());
        }
        return builder.build();
    }

    /**
     * The proxy for an Azure Service Bus client, with no proxy authentication, or empty for a direct
     * connection. A proxy on {@code localhost} is reached on {@code 127.0.0.1}.
     */
    public Optional<ProxyOptions> serviceBusProxyOptions() {
        if (proxyAddress == null) {
            return Optional.empty();
        }
        String host = LOCALHOST.equalsIgnoreCase(proxyAddress.getHostString())
            ? IPV4_LOOPBACK
            : proxyAddress.getHostString();
        return Optional.of(new ProxyOptions(
            ProxyAuthenticationType.NONE,
            new Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved(host, proxyAddress.getPort())),
            null,
            null));
    }

    private static InetSocketAddress parse(String proxyUrl) {
        URI proxyUri;
        try {
            proxyUri = URI.create(proxyUrl);
        } catch (IllegalArgumentException e) {
            throw unusable(proxyUrl, ExceptionWithoutInput.standingInFor(e));
        }
        if (proxyUri.getHost() == null || proxyUri.getPort() == -1) {
            throw unusable(proxyUrl, null);
        }
        try {
            return InetSocketAddress.createUnresolved(proxyUri.getHost(), proxyUri.getPort());
        } catch (IllegalArgumentException e) {
            throw unusable(proxyUrl, ExceptionWithoutInput.standingInFor(e));
        }
    }

    private static IllegalStateException unusable(String proxyUrl, Throwable cause) {
        return new IllegalStateException(
            "HTTP_PROXY cannot be used, expected http://host:port: " + redactCredentials(proxyUrl), cause);
    }

    static String redactCredentials(String proxyUrl) {
        return proxyUrl.replaceFirst("(?s)^([^/@]*//)?.*@", "$1***@");
    }
}
