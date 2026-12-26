FROM eclipse-temurin:21-jre
WORKDIR /app
COPY target/ticket-service-*.jar ticket.jar
USER 10001
EXPOSE 8087
ENTRYPOINT ["java", "-jar", "ticket.jar"]
