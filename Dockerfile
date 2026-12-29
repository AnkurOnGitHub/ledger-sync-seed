FROM gradle:8.10-jdk21
WORKDIR /app
COPY . .
RUN gradle --no-daemon installDist
CMD ["build/install/ledger-sync/bin/ledger-sync", "all"]
