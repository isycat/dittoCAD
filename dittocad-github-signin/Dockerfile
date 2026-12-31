# The sign-in endpoint as Cloud Run runs it. Built from what :dittocad-github-signin:installDist lays out, which
# tools/deploy/github-sign-in-setup.py does before it hands this folder over.
FROM eclipse-temurin:25-jre
COPY lib /app/lib
USER 1000
CMD ["java", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", "-cp", "/app/lib/*", "dittocad.github.signin.MainKt"]
