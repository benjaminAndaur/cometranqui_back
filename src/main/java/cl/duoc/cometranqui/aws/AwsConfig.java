package cl.duoc.cometranqui.aws;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.kinesis.KinesisClient;
import software.amazon.awssdk.services.lambda.LambdaClient;
import software.amazon.awssdk.services.sqs.SqsClient;

/**
 * Clientes del AWS SDK v2. Usan la cadena de credenciales por defecto: en EC2 el perfil de instancia
 * (LabInstanceProfile → LabRole) y en el PC el perfil de {@code ~/.aws/credentials} indicado en {@code AWS_PROFILE}.
 * Ninguna clave queda en el código ni en el repositorio.
 */
@Configuration
public class AwsConfig {

    @Bean(destroyMethod = "close")
    SqsClient sqsClient(@Value("${app.aws.region}") String region) {
        return SqsClient.builder().region(Region.of(region)).build();
    }

    @Bean(destroyMethod = "close")
    KinesisClient kinesisClient(@Value("${app.aws.region}") String region) {
        return KinesisClient.builder().region(Region.of(region)).build();
    }

    @Bean(destroyMethod = "close")
    LambdaClient lambdaClient(@Value("${app.aws.region}") String region) {
        return LambdaClient.builder().region(Region.of(region)).build();
    }
}
