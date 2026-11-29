/* 影视仓 0.2 原型静态服务器：只读，无依赖。
   /img 反向代理到 8903 的图片代理，保证手机和电脑都能看到同一批海报。 */
const http = require('http');
const fs = require('fs');
const path = require('path');

const ROOT = __dirname;
const PORT = Number(process.env.PORT || 8904);
const IMG_UPSTREAM = process.env.IMG_UPSTREAM || 'http://127.0.0.1:8903';
const MIME = {
  '.html': 'text/html; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.webp': 'image/webp',
  '.ico': 'image/x-icon'
};

function send(res, status, body, type = 'text/plain; charset=utf-8') {
  res.writeHead(status, { 'Content-Type': type, 'Cache-Control': 'no-store' });
  res.end(body);
}

function proxyImage(req, res) {
  const upstream = new URL(req.url, IMG_UPSTREAM);
  const request = http.get(upstream, {
    headers: {
      'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131 Safari/537.36',
      'Referer': 'http://localhost:8903/'
    }
  }, (upstreamRes) => {
    if (upstreamRes.statusCode >= 400) {
      upstreamRes.resume();
      send(res, 502, 'poster unavailable');
      return;
    }
    res.writeHead(upstreamRes.statusCode || 200, {
      'Content-Type': upstreamRes.headers['content-type'] || 'image/jpeg',
      'Cache-Control': 'public, max-age=3600'
    });
    upstreamRes.pipe(res);
  });
  request.setTimeout(15000, () => {
    request.destroy(new Error('poster timeout'));
  });
  request.on('error', () => send(res, 502, 'poster unavailable'));
}

const server = http.createServer((req, res) => {
  let pathname;
  try {
    pathname = decodeURIComponent(new URL(req.url, 'http://localhost').pathname);
  } catch (_) {
    send(res, 400, 'bad request');
    return;
  }

  if (pathname.startsWith('/img')) {
    proxyImage(req, res);
    return;
  }
  if (pathname === '/health') {
    send(res, 200, JSON.stringify({ ok: true, service: 'yingyin-v02-prototype' }), 'application/json');
    return;
  }
  if (pathname === '/') pathname = '/index.html';

  const filePath = path.normalize(path.join(ROOT, pathname));
  if (!filePath.startsWith(ROOT + path.sep) && filePath !== path.join(ROOT, 'index.html')) {
    send(res, 403, 'forbidden');
    return;
  }
  fs.readFile(filePath, (error, data) => {
    if (error) {
      send(res, 404, 'not found');
      return;
    }
    send(res, 200, data, MIME[path.extname(filePath).toLowerCase()] || 'application/octet-stream');
  });
});

server.listen(PORT, '0.0.0.0', () => {
  console.log(`影视仓 0.2 原型: http://localhost:${PORT}`);
  console.log(`手机同 Wi-Fi: http://<本机IP>:${PORT}`);
});
