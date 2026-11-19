# ---- Build stage: compile the Spring Boot jar ----
FROM eclipse-temurin:21-jdk AS build
WORKDIR /app

COPY .mvn .mvn
COPY mvnw pom.xml ./
# mvnw may have Windows line endings when built from a Windows checkout
RUN sed -i 's/\r$//' mvnw && chmod +x mvnw

COPY src src
RUN ./mvnw -B -ntp -DskipTests package

# ---- Run stage: small JRE image with only the jar ----
FROM eclipse-temurin:21-jre
WORKDIR /app

RUN useradd --system --create-home swiftdrop
COPY --from=build /app/target/*.jar app.jar
USER swiftdrop

EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
