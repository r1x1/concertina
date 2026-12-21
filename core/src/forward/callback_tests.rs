use super::*;
use tokio::net::TcpListener;
use tokio_tungstenite::{WebSocketStream, tungstenite::protocol::Role};

fn request(port: u16) -> Request {
    Request {
        endpoint: Endpoint::new("http://127.0.0.1:1", Duration::from_millis(100)).unwrap(),
        session: "unused".into(),
        route: String::new(),
        host: "127.0.0.1".into(),
        port,
        local_port: port,
        id: "callback-test".into(),
    }
}

#[tokio::test]
async fn exact_loopback_only_no_retry_or_replacement() {
    let occupied = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let port = occupied.local_addr().unwrap().port();
    for (host, local) in [("127.0.0.1", 0), ("127.0.0.1", port), ("host.test", port)] {
        let mut req = request(port);
        req.host = host.into();
        req.local_port = local;
        let (_stop, cancel) = oneshot::channel();
        let error = tokio::time::timeout(
            Duration::from_millis(500),
            run_with_lifetime(req, Lifetime::Callback, cancel, |_| panic!("Contacted Rex")),
        )
        .await
        .unwrap()
        .unwrap_err();
        if host == "127.0.0.1" && local == port {
            assert_eq!(
                error.downcast_ref::<std::io::Error>().unwrap().kind(),
                std::io::ErrorKind::AddrInUse
            );
        } else {
            assert!(error.downcast_ref::<std::io::Error>().is_none());
        }
    }
}

#[tokio::test]
async fn terminal_failure_releases_an_unsaved_listener_without_reconnecting() {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let port = listener.local_addr().unwrap().port();
    drop(listener);
    let (_stop, cancel) = oneshot::channel();
    let states = std::cell::RefCell::new(Vec::new());
    tokio::time::timeout(
        Duration::from_secs(2),
        run_with_lifetime(request(port), Lifetime::Callback, cancel, |v| {
            states.borrow_mut().push(v["phase"].clone());
        }),
    )
    .await
    .unwrap()
    .unwrap();
    assert_eq!(*states.borrow(), vec![json!("connecting"), json!("failed")]);
    drop(TcpListener::bind(("127.0.0.1", port)).await.unwrap());
}

async fn browser_exchange(bytes: &'static [u8], keep_alive: bool) -> bool {
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let mut browser = TcpStream::connect(listener.local_addr().unwrap())
        .await
        .unwrap();
    let (socket, _) = listener.accept().await.unwrap();
    let (client, remote) = tokio::io::duplex(4096);
    let mut server: Ws =
        Box::new(WebSocketStream::from_raw_socket(remote, Role::Server, None).await);
    let mut tunnel: Ws =
        Box::new(WebSocketStream::from_raw_socket(client, Role::Client, None).await);
    let relay = tokio::spawn(async move { pipe(&mut tunnel, socket, true).await.unwrap() });
    browser.write_all(bytes).await.unwrap();
    if bytes.is_empty() {
        browser.shutdown().await.unwrap();
    }
    assert_eq!(
        transport::receive(&mut server).await.unwrap(),
        Message::Binary(bytes.into())
    );
    if !bytes.is_empty() {
        let reply = b"HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nOK";
        server
            .send(Message::Binary(reply.as_slice().into()))
            .await
            .unwrap();
        let mut response = vec![0; reply.len()];
        browser.read_exact(&mut response).await.unwrap();
        assert_eq!(&response, reply);
    }
    if !keep_alive {
        server
            .send(Message::Binary(Default::default()))
            .await
            .unwrap();
    }
    tokio::time::timeout(Duration::from_secs(5), relay)
        .await
        .unwrap()
        .unwrap()
}

#[tokio::test]
async fn preconnect_is_not_a_callback_and_keep_alive_does_not_hold_the_port() {
    assert!(!browser_exchange(b"", false).await);
    assert!(browser_exchange(b"GET / HTTP/1.0\r\n\r\n", false).await);
    assert!(browser_exchange(b"GET /callback HTTP/1.1\r\n\r\n", true).await);
}
