FROM eclipse-temurin:21-jre
RUN mkdir /data && chown 1000:1000 /data
COPY macrotrack-server.jar /app.jar
RUN printf '#!/bin/sh\nexec java -jar /app.jar account "$@"\n' > /usr/local/bin/account && chmod 755 /usr/local/bin/account
USER 1000
VOLUME /data
EXPOSE 1987
CMD ["java", "-Xmx256m", "-jar", "/app.jar"]
