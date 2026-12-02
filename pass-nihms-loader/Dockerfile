FROM eclipse-temurin:17.0.21.1_2-jre-noble

WORKDIR /app

COPY target/pass-nihms-loader-*-exec.jar pass-nihms-loader-exec.jar
COPY entrypoint.sh .

RUN apt update \
    && apt --no-install-recommends install -y curl \
    && chmod +x entrypoint.sh \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd -g 1432 passnlgroup \
    && useradd -m -u 1532 -g passnlgroup passnluser \
    && chown -R passnluser:passnlgroup /app

USER passnluser

ENTRYPOINT ["./entrypoint.sh"]