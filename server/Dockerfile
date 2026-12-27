FROM eclipse-temurin:21-jre
RUN mkdir /data && chown 1000:1000 /data
COPY macrotrack-server.jar /app.jar
USER 1000
VOLUME /data
EXPOSE 1987
CMD ["java", "-Xmx256m", "-jar", "/app.jar"]
