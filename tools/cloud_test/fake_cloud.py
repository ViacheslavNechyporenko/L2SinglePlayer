# Companion (09.12, ADR-0037): a fake cloud service for tools\cloud_test (AiCloud). Listens on 127.0.0.1:<port from argv> only.
# Both kinds: POST .../v1/messages (anthropic) and POST .../chat/completions (openai); GET .../v1/models and .../models.
# The test sets the behaviour with POST /set (JSON): mode = ok | http | slow | garbage | stop | reject_schema | reject_max_tokens,
# status (mode http), error (text of the error), retry_after (header of mode http), delay (seconds, mode slow), stop (stop_reason,
# mode stop), text (the model's answer), usage {in, out, cache_write, cache_read}, thinking (true - a thinking block before the text).
# GET /hits - the requests seen (path, method, headers, body parsed when JSON); GET /clear - forget them; GET /health - "ok".
import http.server, socketserver, json, sys, time, threading

PORT = int(sys.argv[1])
LOCK = threading.Lock()
HITS = []
CONF = {'mode': 'ok', 'text': '{"say":"hi"}', 'usage': {'in': 10, 'out': 5, 'cache_write': 0, 'cache_read': 0}}


class H(http.server.BaseHTTPRequestHandler):
    protocol_version = 'HTTP/1.1'

    def log_message(self, *a):
        pass

    def reply(self, status, obj=None, raw=None, headers=None):
        data = raw if raw is not None else json.dumps(obj).encode('utf-8')
        self.send_response(status)
        self.send_header('Content-Type', 'application/json')
        self.send_header('Content-Length', str(len(data)))
        for k, v in (headers or {}).items():
            self.send_header(k, v)
        self.end_headers()
        self.wfile.write(data)

    def hit(self, body):
        with LOCK:
            HITS.append({'path': self.path, 'method': self.command, 'headers': {k.lower(): v for k, v in self.headers.items()}, 'body': body})

    def do_GET(self):
        if self.path == '/health':
            return self.reply(200, raw=b'ok')
        if self.path == '/hits':
            with LOCK:
                return self.reply(200, HITS)
        if self.path == '/clear':
            with LOCK:
                HITS.clear()
            return self.reply(200, {'ok': True})
        self.hit(None)
        if self.path.split('?')[0].endswith('/models'):
            return self.reply(200, {'data': [{'id': 'claude-haiku-5-5'}, {'id': 'claude-opus-5-5'}, {'id': 'gpt-test'}]})
        return self.reply(404, {'error': {'message': 'no such path'}})

    def do_POST(self):
        raw = self.rfile.read(int(self.headers.get('Content-Length', 0)))
        if self.path == '/set':
            conf = json.loads(raw)
            with LOCK:
                CONF.clear()
                CONF.update({'mode': 'ok', 'text': '{"say":"hi"}', 'usage': {'in': 10, 'out': 5, 'cache_write': 0, 'cache_read': 0}})
                CONF.update(conf)
            return self.reply(200, {'ok': True})
        try:
            body = json.loads(raw)
        except Exception:
            body = raw.decode('utf-8', 'replace')
        self.hit(body)
        with LOCK:
            conf = json.loads(json.dumps(CONF))
        anthropic = self.path.endswith('/v1/messages')
        mode = conf['mode']
        if mode == 'http':
            headers = {'retry-after': str(conf['retry_after'])} if 'retry_after' in conf else {}
            return self.reply(conf.get('status', 500), {'type': 'error', 'error': {'type': 'x', 'message': conf.get('error', 'failure')}}, headers=headers)
        if mode == 'slow':
            time.sleep(conf.get('delay', 7))
        if mode == 'garbage':
            return self.reply(200, raw=b'<html>not json at all')
        if mode == 'reject_schema' and isinstance(body, dict) and body.get('response_format', {}).get('type') == 'json_schema':
            return self.reply(400, {'error': {'message': "Invalid parameter: 'response_format' of type 'json_schema' is not supported with this model"}})
        if mode == 'reject_max_tokens' and isinstance(body, dict) and 'max_tokens' in body:
            return self.reply(400, {'error': {'message': "Unsupported parameter: 'max_tokens' is not supported with this model. Use 'max_completion_tokens' instead."}})
        u = conf['usage']
        if anthropic:
            content = []
            if conf.get('thinking'):
                content.append({'type': 'thinking', 'thinking': 'THINKING-TEXT', 'signature': 'x'})
            content.append({'type': 'text', 'text': conf['text']})
            return self.reply(200, {'id': 'msg_1', 'type': 'message', 'role': 'assistant', 'content': content,
                                    'stop_reason': conf.get('stop', 'end_turn') if mode == 'stop' else 'end_turn',
                                    'usage': {'input_tokens': u['in'], 'cache_creation_input_tokens': u.get('cache_write', 0),
                                              'cache_read_input_tokens': u.get('cache_read', 0), 'output_tokens': u['out']}})
        return self.reply(200, {'id': 'c1', 'choices': [{'index': 0, 'message': {'role': 'assistant', 'content': conf['text']}, 'finish_reason': 'stop'}],
                                'usage': {'prompt_tokens': u['in'], 'completion_tokens': u['out']}})


class S(socketserver.ThreadingMixIn, http.server.HTTPServer):
    daemon_threads = True
    allow_reuse_address = False


S(('127.0.0.1', PORT), H).serve_forever()
