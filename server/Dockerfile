FROM eclipse-temurin:21-jre
RUN apt-get update && apt-get install -y --no-install-recommends poppler-utils && rm -rf /var/lib/apt/lists/*
RUN mkdir /data && chown 1000:1000 /data
COPY macrotrack-server.jar /app.jar
RUN for c in account menu gemini homeai admin; do printf '#!/bin/sh\nexec java -jar /app.jar %s "$@"\n' $c > /usr/local/bin/$c && chmod 755 /usr/local/bin/$c; done
USER 1000
VOLUME /data
EXPOSE 1987 1988
CMD ["java", "-Xmx384m", "-jar", "/app.jar"]
