use crate::log;
use crossbeam_channel::{Sender, TrySendError, bounded};
use std::collections::VecDeque;
use std::io::{BufRead, BufReader, Read, Write};
use std::net::{TcpListener, TcpStream};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use std::thread;
use std::time::Duration;

pub const LOG_HTTP_PORT: u16 = 48484;
const MAX_BUFFERED_LINES: usize = 4000;
const SUBSCRIBER_QUEUE: usize = 512;

static SUBSCRIBERS: OnceLock<Mutex<Vec<Sender<String>>>> = OnceLock::new();
static BUFFER: OnceLock<Mutex<VecDeque<String>>> = OnceLock::new();
static SERVING: AtomicBool = AtomicBool::new(false);

fn subscribers() -> &'static Mutex<Vec<Sender<String>>> {
    SUBSCRIBERS.get_or_init(|| Mutex::new(Vec::new()))
}

fn buffer() -> &'static Mutex<VecDeque<String>> {
    BUFFER.get_or_init(|| Mutex::new(VecDeque::new()))
}

pub fn available() -> bool {
    SERVING.load(Ordering::Relaxed)
}

pub fn push(line: &str) {
    let text = line.trim_end_matches('\n').to_owned();
    if let Ok(mut buf) = buffer().lock() {
        buf.push_back(text.clone());
        while buf.len() > MAX_BUFFERED_LINES {
            buf.pop_front();
        }
    }
    if let Ok(mut subs) = subscribers().lock() {
        subs.retain(|tx| match tx.try_send(text.clone()) {
            Ok(_) => true,
            Err(TrySendError::Full(_)) => true,
            Err(TrySendError::Disconnected(_)) => false,
        });
    }
}

fn snapshot() -> Vec<String> {
    buffer()
        .lock()
        .map(|b| b.iter().cloned().collect())
        .unwrap_or_default()
}

pub fn spawn(stop: Arc<AtomicBool>) {
    thread::Builder::new()
        .name("ae-log-http".into())
        .spawn(move || {
            let listener = match TcpListener::bind(("127.0.0.1", LOG_HTTP_PORT)) {
                Ok(l) => l,
                Err(e) => {
                    log::log_warn(&format!("log page bind 127.0.0.1:{LOG_HTTP_PORT} failed: {e}"));
                    return;
                }
            };
            let _ = listener.set_nonblocking(true);
            SERVING.store(true, Ordering::Relaxed);
            log::log_info(&format!(
                "log page listening on http://127.0.0.1:{LOG_HTTP_PORT}/"
            ));
            while !stop.load(Ordering::Relaxed) {
                match listener.accept() {
                    Ok((stream, _peer)) => {
                        let stop_client = stop.clone();
                        thread::spawn(move || handle(stream, stop_client));
                    }
                    Err(e) if e.kind() == std::io::ErrorKind::WouldBlock => {
                        thread::sleep(Duration::from_millis(120));
                    }
                    Err(_) => thread::sleep(Duration::from_millis(120)),
                }
            }
        })
        .expect("spawn log http");
}

fn handle(mut stream: TcpStream, stop: Arc<AtomicBool>) {
    let _ = stream.set_nonblocking(false);
    let _ = stream.set_read_timeout(Some(Duration::from_secs(10)));
    let _ = stream.set_write_timeout(Some(Duration::from_secs(10)));
    let _ = stream.set_nodelay(true);
    let mut reader = BufReader::new(match stream.try_clone() {
        Ok(s) => s,
        Err(_) => return,
    });
    let mut request = String::new();
    if reader.read_line(&mut request).is_err() {
        return;
    }
    let mut content_length = 0usize;
    loop {
        let mut header = String::new();
        if reader.read_line(&mut header).is_err() {
            return;
        }
        let line = header.trim_end();
        if line.is_empty() {
            break;
        }
        let lower = line.to_ascii_lowercase();
        if let Some(rest) = lower.strip_prefix("content-length:") {
            content_length = rest.trim().parse().unwrap_or(0);
        }
    }
    if content_length > 0 {
        let mut body = vec![0u8; content_length.min(4096)];
        let _ = reader.read_exact(&mut body);
    }

    let path = request.split_whitespace().nth(1).unwrap_or("/").to_owned();
    let path = path.split('?').next().unwrap_or("/").to_owned();

    match path.as_str() {
        "/" | "/index.html" => serve_index(&mut stream),
        "/events" => serve_events(stream, stop),
        "/clear" => {
            log::clear();
            let _ = write_simple(&mut stream, "200 OK", "text/plain", "ok");
        }
        "/open-folder" => {
            crate::logview::open_folder();
            let _ = write_simple(&mut stream, "200 OK", "text/plain", "ok");
        }
        "/state" => {
            let body = format!(
                "{{\"path\":\"{}\",\"size\":{},\"max\":{},\"files\":{},\"lines\":{}}}",
                escape_json(&log::log_path().to_string_lossy()),
                log::current_size(),
                log::MAX_LOG_BYTES,
                log::MAX_LOG_FILES,
                snapshot().len()
            );
            let _ = write_simple(&mut stream, "200 OK", "application/json", &body);
        }
        _ => {
            let _ = write_simple(&mut stream, "404 Not Found", "text/plain", "not found");
        }
    }
}

fn escape_json(text: &str) -> String {
    text.replace('\\', "\\\\").replace('"', "\\\"")
}

fn write_simple(stream: &mut TcpStream, status: &str, mime: &str, body: &str) -> std::io::Result<()> {
    let head = format!(
        "HTTP/1.1 {status}\r\nContent-Type: {mime}; charset=utf-8\r\nContent-Length: {}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n",
        body.len()
    );
    stream.write_all(head.as_bytes())?;
    stream.write_all(body.as_bytes())?;
    stream.flush()
}

fn serve_index(stream: &mut TcpStream) {
    let page = PAGE.as_bytes();
    let head = format!(
        "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: {}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n",
        page.len()
    );
    let _ = stream.write_all(head.as_bytes());
    let _ = stream.write_all(page);
    let _ = stream.flush();
}

fn serve_events(mut stream: TcpStream, stop: Arc<AtomicBool>) {
    let head = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream; charset=utf-8\r\nCache-Control: no-cache\r\nConnection: keep-alive\r\nX-Accel-Buffering: no\r\n\r\n";
    if stream.write_all(head.as_bytes()).is_err() {
        return;
    }
    let (tx, rx) = bounded::<String>(SUBSCRIBER_QUEUE);
    if let Ok(mut subs) = subscribers().lock() {
        subs.push(tx);
    }
    for line in snapshot() {
        if stream
            .write_all(format!("data: {}\n\n", sanitize(&line)).as_bytes())
            .is_err()
        {
            return;
        }
    }
    let _ = stream.flush();
    let mut last_meta = std::time::Instant::now();
    while !stop.load(Ordering::Relaxed) {
        match rx.recv_timeout(Duration::from_millis(500)) {
            Ok(line) => {
                if stream
                    .write_all(format!("data: {}\n\n", sanitize(&line)).as_bytes())
                    .is_err()
                {
                    break;
                }
                if stream.flush().is_err() {
                    break;
                }
            }
            Err(crossbeam_channel::RecvTimeoutError::Timeout) => {
                if last_meta.elapsed() >= Duration::from_secs(2) {
                    last_meta = std::time::Instant::now();
                    let meta = format!(
                        "event: meta\ndata: {{\"size\":{},\"lines\":{}}}\n\n",
                        log::current_size(),
                        snapshot().len()
                    );
                    if stream.write_all(meta.as_bytes()).is_err() {
                        break;
                    }
                    if stream.flush().is_err() {
                        break;
                    }
                }
            }
            Err(crossbeam_channel::RecvTimeoutError::Disconnected) => break,
        }
    }
}

fn sanitize(line: &str) -> String {
    line.replace('\r', " ")
}

const PAGE: &str = r##"<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Æ SANDBOX · Live log</title>
<style>
  :root {
    --bg: #000;
    --panel: #0d1012;
    --line: #1c2226;
    --text: #cfd6dc;
    --dim: #7d8790;
    --lime: #b6ff3b;
    --info: #c8c8c8;
    --warn: #ffb450;
    --error: #ff5c5c;
  }
  * { box-sizing: border-box; }
  html, body { height: 100%; margin: 0; }
  body {
    background: var(--bg);
    color: var(--text);
    font-family: "Cascadia Mono", "Consolas", "SFMono-Regular", ui-monospace, monospace;
    display: flex;
    flex-direction: column;
    overflow: hidden;
  }
  header {
    display: flex;
    align-items: center;
    gap: 14px;
    padding: 10px 14px;
    background: var(--panel);
    border-bottom: 1px solid var(--line);
    font-size: 12px;
    flex: 0 0 auto;
  }
  .brand { color: var(--lime); font-weight: 700; letter-spacing: .08em; }
  .path { color: var(--dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; max-width: 42vw; }
  .stat { color: var(--dim); white-space: nowrap; }
  .dot { width: 8px; height: 8px; border-radius: 50%; background: var(--dim); display: inline-block; margin-right: 6px; }
  .dot.on { background: var(--lime); box-shadow: 0 0 8px var(--lime); }
  .grow { flex: 1 1 auto; }
  button {
    font: inherit;
    color: var(--text);
    background: #161b1e;
    border: 1px solid var(--line);
    border-radius: 8px;
    padding: 6px 12px;
    cursor: pointer;
  }
  button:hover { border-color: #2c363c; }
  button.danger { color: var(--error); }
  #log {
    flex: 1 1 auto;
    margin: 0;
    padding: 12px 14px 40px;
    overflow: auto;
    white-space: pre;
    line-height: 1.45;
    font-size: 12.5px;
    tab-size: 4;
  }
  #log .ln { display: block; white-space: pre; }
  .INFO { color: var(--info); }
  .WARN { color: var(--warn); }
  .ERROR { color: var(--error); }
  .OTHER { color: var(--dim); }
  .time { color: #5f6b74; }
  .lvl { font-weight: 700; }
  #jump {
    position: fixed;
    right: 18px;
    bottom: 18px;
    display: none;
    background: var(--lime);
    color: #000;
    font-weight: 700;
    border: 0;
  }
</style>
</head>
<body>
<header>
  <span class="brand">Æ SANDBOX</span>
  <span class="path" id="path">log</span>
  <span class="stat" id="size">0 MB</span>
  <span class="stat" id="lines">0 lines</span>
  <span class="grow"></span>
  <span class="stat"><span class="dot" id="dot"></span><span id="live">connecting</span></span>
  <button id="folder">Open folder</button>
  <button id="clear" class="danger">Clear</button>
</header>
<pre id="log"></pre>
<button id="jump">Jump to latest</button>
<script>
(function () {
  var log = document.getElementById('log');
  var dot = document.getElementById('dot');
  var live = document.getElementById('live');
  var sizeEl = document.getElementById('size');
  var linesEl = document.getElementById('lines');
  var pathEl = document.getElementById('path');
  var jump = document.getElementById('jump');
  var follow = true;
  var count = 0;

  function fmtSize(bytes) {
    if (bytes >= 1048576) return (bytes / 1048576).toFixed(2) + ' MB';
    if (bytes >= 1024) return (bytes / 1024).toFixed(0) + ' KB';
    return bytes + ' B';
  }

  function nearBottom() {
    return log.scrollHeight - log.scrollTop - log.clientHeight < 40;
  }

  function addLine(text) {
    var m = /^(\d\d:\d\d:\d\d\.\d\d\d)\s+(INFO|WARN|ERROR)\s+(.*)$/.exec(text);
    var row = document.createElement('span');
    row.className = 'ln';
    var level = 'OTHER';
    if (m) {
      level = m[2];
      var t = document.createElement('span');
      t.className = 'time';
      t.textContent = m[1] + '  ';
      var l = document.createElement('span');
      l.className = 'lvl ' + level;
      l.textContent = m[2];
      var pad = document.createElement('span');
      pad.textContent = m[2].length < 5 ? '   ' : '  ';
      var body = document.createElement('span');
      body.className = level;
      body.textContent = m[3];
      row.appendChild(t);
      row.appendChild(l);
      row.appendChild(pad);
      row.appendChild(body);
    } else {
      row.className = 'ln OTHER';
      row.textContent = text;
    }
    log.appendChild(row);
    log.appendChild(document.createTextNode('\n'));
    count += 1;
    linesEl.textContent = count + ' lines';
    if (follow) log.scrollTop = log.scrollHeight;
  }

  log.addEventListener('scroll', function () {
    follow = nearBottom();
    jump.style.display = follow ? 'none' : 'block';
  });

  jump.addEventListener('click', function () {
    follow = true;
    log.scrollTop = log.scrollHeight;
    jump.style.display = 'none';
  });

  document.getElementById('clear').addEventListener('click', function () {
    fetch('/clear', { method: 'POST' }).then(function () {
      log.textContent = '';
      count = 0;
      linesEl.textContent = '0 lines';
      follow = true;
      jump.style.display = 'none';
    });
  });

  document.getElementById('folder').addEventListener('click', function () {
    fetch('/open-folder', { method: 'POST' });
  });

  fetch('/state').then(function (r) { return r.json(); }).then(function (s) {
    pathEl.textContent = s.path;
    pathEl.title = s.path;
    sizeEl.textContent = fmtSize(s.size) + ' / ' + fmtSize(s.max);
  }).catch(function () {});

  var es = new EventSource('/events');
  es.onopen = function () {
    dot.className = 'dot on';
    live.textContent = 'live';
  };
  es.onerror = function () {
    dot.className = 'dot';
    live.textContent = 'reconnecting';
  };
  es.onmessage = function (ev) { addLine(ev.data); };
  es.addEventListener('meta', function (ev) {
    try {
      var m = JSON.parse(ev.data);
      sizeEl.textContent = fmtSize(m.size) + ' / ' + fmtSize(1048576);
    } catch (e) {}
  });
})();
</script>
</body>
</html>
"##;
