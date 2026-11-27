import http from 'node:http';

const page = `<!doctype html>
<html><head><meta charset="utf-8"><title>Mock Checkout</title>
<style>body{font-family:Segoe UI;background:#0b0d12;color:#e9edf7;padding:40px}input{display:block;margin:8px 0;padding:8px;width:320px}button{padding:10px 18px;background:#ff7a59;border:0;border-radius:8px;font-weight:700}</style>
</head><body>
<h1>Mock Store</h1><p>Running shoes — $89.00</p>
<div class="order-total" id="order-total">Total: $89.00</div>
<form method="post" action="/pay">
<input name="cardnumber" autocomplete="cc-number" placeholder="Card number">
<input name="exp" autocomplete="cc-exp" placeholder="MM/YY">
<input name="cvv" autocomplete="cc-csc" placeholder="CVV">
<input name="holder" autocomplete="cc-name" placeholder="Name on card">
<button type="submit">Place order</button>
</form></body></html>`;

const server = http.createServer((req, res) => {
  if (req.method === 'POST') {
    let body = '';
    req.on('data', (chunk) => (body += chunk));
    req.on('end', () => {
      const params = new URLSearchParams(body);
      const number = String(params.get('cardnumber') ?? '').replace(/\D/g, '');
      const cvv = String(params.get('cvv') ?? '');
      const ok = number === '4111111111111111' && cvv === '123';
      res.writeHead(200, { 'content-type': 'text/html' });
      res.end(
        ok
          ? '<html><body style="background:#0b0d12;color:#5fd48a;font-family:Segoe UI;padding:40px"><h1>PAID</h1><p>ORDER-42</p></body></html>'
          : '<html><body style="background:#0b0d12;color:#ff5f6d;font-family:Segoe UI;padding:40px"><h1>FAILED</h1></body></html>',
      );
    });
    return;
  }
  res.writeHead(200, { 'content-type': 'text/html' });
  res.end(page);
});

server.listen(8099, '127.0.0.1', () => console.log('mock checkout on http://127.0.0.1:8099'));
