FROM eclipse-temurin:21-jre
WORKDIR /app
COPY target/mcp-server-*.jar mcp-server.jar
USER 10001
EXPOSE 8088
ENTRYPOINT ["java", "-jar", "mcp-server.jar"]
