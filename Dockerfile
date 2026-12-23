FROM eclipse-temurin:17-jre
WORKDIR /app
COPY target/notification-service-0.1.0-SNAPSHOT.jar /app/notification-service.jar
USER 10001:10001
ENTRYPOINT ["java", "-jar", "/app/notification-service.jar"]
