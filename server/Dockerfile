FROM rust:1-slim-bookworm AS build
WORKDIR /app
COPY . .
RUN cargo build --release --locked

FROM gcr.io/distroless/cc-debian12:nonroot
COPY --from=build /app/target/release/phup-server /phup-server
EXPOSE 8080
CMD ["/phup-server"]
