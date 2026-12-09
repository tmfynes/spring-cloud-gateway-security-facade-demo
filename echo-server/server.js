'use strict';
const http = require('node:http');

const port = process.env.PORT || 8081;

// Minimal echo server: returns what it received. No security logic on purpose.
const server = http.createServer((req, res) => {
  const chunks = [];
  req.on('data', (c) => chunks.push(c));
  req.on('end', () => {
    const url = new URL(req.url, 'http://localhost');
    const body = JSON.stringify({
      method: req.method,
      path: url.pathname,
      query: Object.fromEntries(url.searchParams),
      headers: req.headers,
      body: Buffer.concat(chunks).toString('utf8'),
    }, null, 2);
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(body);
  });
});

server.listen(port, () => console.log(`echo-server listening on ${port}`));
