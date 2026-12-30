package uk.gov.defra.cdp.dynamicsgateway.configuration;

import com.azure.messaging.servicebus.ServiceBusClientBuilder;
import com.azure.messaging.servicebus.ServiceBusSenderClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Slf4j
@Configuration
@EnableConfigurationProperties(AzureServiceBusConfig.class)
public class AzureServiceBusClientConfig {

    @Bean
    public ServiceBusSenderClient serviceBusSenderClient(
            AzureServiceBusConfig config, ProxyConfig proxyConfig) {
        var builder = new ServiceBusClientBuilder()
            .transportType(config.transportType())
            .connectionString(config.connectionString());

        proxyConfig.serviceBusProxyOptions()
            .ifPresent(proxy -> {
                log.info("Applying explicit Service Bus proxy options");
                builder.proxyOptions(proxy);
            });

        return builder.sender().buildClient();
    }
}
