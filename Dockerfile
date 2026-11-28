# Imagen para desplegar el backend (Render, Koyeb o cualquier sitio con Docker).
#
# Dos etapas: la primera compila con el JDK y Maven; la segunda solo lleva el
# JRE y el .jar, asi la imagen final pesa la mitad.

FROM eclipse-temurin:21-jdk AS compilacion
WORKDIR /app
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -q -B dependency:go-offline
COPY src src
# Las pruebas necesitan una base de datos que aqui no hay.
RUN ./mvnw -q -B package -DskipTests

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=compilacion /app/target/*.jar app.jar
# La capa gratuita de Render da 512 MB. Sin estos limites la JVM calcula su
# memoria como si tuviera la maquina entera y el contenedor muere por OOM.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70 -XX:+UseSerialGC -Xss512k -XX:TieredStopAtLevel=1"
ENV SPRING_PROFILES_ACTIVE=prod
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
