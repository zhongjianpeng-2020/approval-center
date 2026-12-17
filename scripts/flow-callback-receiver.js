// 临时验收用：打印收到请求的回调节点接收端（随机端口）
const http = require('http');
const requestedPort = parseInt(process.argv[2] || '0', 10);
const server = http.createServer(function (req, res) {
  let body = '';
  req.setEncoding('utf8');
  req.on('data', function (chunk) { body += chunk; });
  req.on('end', function () {
    console.log('[' + new Date().toISOString() + '] ' + req.method + ' ' + req.url);
    console.log('  x-token=' + req.headers['x-token'] + ' content-type=' + req.headers['content-type']);
    console.log('  body=' + body);
    if (req.url.indexOf('/fail') === 0) {
      res.writeHead(500, { 'Content-Type': 'application/json' });
      res.end('{"error":"forced"}');
      return;
    }
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end('{"received":true}');
  });
});
server.listen(requestedPort, '127.0.0.1', function () {
  console.log('listening on http://127.0.0.1:' + server.address().port);
});
