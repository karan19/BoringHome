FROM python:3.13-slim
WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt gunicorn==23.0.0 && useradd --system --uid 10001 manager && mkdir /data && chown manager /data
COPY manage.py settings.py urls.py wsgi.py ./
COPY inbox ./inbox
USER manager
ENV BORING_DATABASE=/data/approvals.sqlite3
EXPOSE 8000
CMD ["gunicorn","--bind","0.0.0.0:8000","--workers","1","--threads","4","--error-logfile","-","wsgi:application"]
