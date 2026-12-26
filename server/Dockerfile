FROM node:22-slim AS painel
WORKDIR /admin
COPY admin/package.json admin/package-lock.json ./
RUN npm ci
COPY admin .
RUN npm run build

FROM rust:1-slim-bookworm AS build
WORKDIR /app
COPY . .
RUN cargo build --release --locked

FROM gcr.io/distroless/cc-debian12:nonroot
COPY --from=build /app/target/release/phup-server /phup-server
COPY --from=painel /admin/dist /admin
EXPOSE 8080
CMD ["/phup-server"]
