FROM nginx:stable-alpine
COPY dist/ /usr/share/nginx/html/

RUN chmod -R a+rX /usr/share/nginx/html
