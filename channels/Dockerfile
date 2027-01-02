# Built from the top of the repository, as it shares the TVs' code: docker build -f channels/Dockerfile -t harbour-channels .
FROM gradle:8.14.3-jdk17 AS build
WORKDIR /src
COPY tv/src/main/java tv/src/main/java
COPY app/src/main/assets/page.css app/src/main/assets/page.js app/src/main/assets/
COPY channels channels
RUN cd channels && gradle --console=plain --no-daemon installDist

# The way out through a VPN. It needs nothing but itself.
FROM golang:1.25 AS tunnel
WORKDIR /src
COPY channels/tunnel/go.mod channels/tunnel/go.sum ./
RUN go mod download
COPY channels/tunnel/*.go ./
RUN CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" -o /tunnel .

FROM eclipse-temurin:17-jre
LABEL org.opencontainers.image.source=https://github.com/sysmoon14/harbour org.opencontainers.image.description="Your live TV channels in one place, for Silo"
COPY --from=build /src/channels/build/install/channels /opt/channels
COPY --from=tunnel /tunnel /opt/channels/tunnel
COPY channels/start.sh /start.sh
# What's kept is owned by nobody:users, as everything else on Unraid is.
# Days and kick-off times are the household's, and without a zone they'd be Greenwich's all summer. Unraid gives its own.
ENV CONFIG=/config PORT=8771 PUID=99 PGID=100 TZ=Europe/London
EXPOSE 8771
HEALTHCHECK --interval=60s --timeout=5s --start-period=30s CMD curl -fsS "http://127.0.0.1:$PORT/health" >/dev/null || exit 1
ENTRYPOINT ["/bin/sh", "/start.sh"]
