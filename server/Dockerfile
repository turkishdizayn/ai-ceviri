# AI Çeviri sunucusu. Depo kökünden derleyin:
#   docker build -f server/Dockerfile -t ai-ceviri-server .
FROM eclipse-temurin:17-jdk AS build
WORKDIR /src
ENV SERVER_ONLY=1
COPY . .
RUN ./gradlew :server:installDist --no-daemon -x test

FROM eclipse-temurin:17-jre
RUN useradd --system --uid 10001 aiceviri
COPY --from=build /src/server/build/install/server /app
USER aiceviri
EXPOSE 8080
CMD ["/app/bin/server"]
