FROM python:3.12-alpine

WORKDIR /app
COPY server.py /app/server.py

USER nobody
ENV PORT=8080
EXPOSE 8080

CMD ["python3", "-u", "/app/server.py"]
