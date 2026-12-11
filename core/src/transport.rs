use anyhow::{Context, Result, bail, ensure};
use futures_util::{Sink, Stream};
use percent_encoding::percent_decode_str;
use std::time::Duration;
use tokio_tungstenite::{
    client_async_with_config, Connector,
    tungstenite::{self, Message, client::IntoClientRequest, protocol::WebSocketConfig},
};
use url::Url;

pub const CONTROL: &str = "rex.control.v1";
pub const TERMINAL: &str = "rex.data.terminal.v1";
pub const MAX_MESSAGE: usize = 1_048_576;

pub trait Socket:
    Stream<Item = Result<Message, tungstenite::Error>>
    + Sink<Message, Error = tungstenite::Error>
    + Unpin
    + Send
{
}
impl<T> Socket for T where
    T: Stream<Item = Result<Message, tungstenite::Error>>
        + Sink<Message, Error = tungstenite::Error>
        + Unpin
        + Send
{
}
pub type Ws = Box<dyn Socket>;

// Session tickets belong to the verified server and route that issued them.
fn tls_connector(url: &Url, scope: u64, draft: bool) -> Option<Connector> {
    if !matches!(url.scheme(),"https"|"wss") {return None}
    use std::{collections::VecDeque,sync::{Arc,LazyLock,Mutex}};
    type Entry=(String,u64,Arc<rustls::ClientConfig>);
    static CONFIGS: LazyLock<Mutex<VecDeque<Entry>>>=LazyLock::new(Mutex::default);
    let mut configs=CONFIGS.lock().unwrap_or_else(|error|error.into_inner());
    if !draft && let Some((_,_,config))=configs.iter().find(|(origin,route,_)|origin==url.as_str() && *route==scope) {
        return Some(Connector::Rustls(config.clone()))
    }
    let roots=rustls::RootCertStore::from_iter(webpki_roots::TLS_SERVER_ROOTS.iter().cloned());
    let config=Arc::new(rustls::ClientConfig::builder().with_root_certificates(roots).with_no_client_auth());
    if !draft {
        if configs.len()>=32 {configs.pop_front();}
        configs.push_back((url.to_string(),scope,config.clone()));
    }
    Some(Connector::Rustls(config))
}

#[derive(Clone)]
pub struct Endpoint {
    url: Url,
    pub timeout: Duration,
    #[cfg(target_os = "android")]
    probe_options: Option<String>,
}

impl Endpoint {
    pub fn new(server: &str, timeout: Duration) -> Result<Self> {
        let url = Url::parse(server).context("use an explicit unix://, https://, http://, wss://, or ws:// URL (host labels are CLI-only)")?;
        ensure!(
            matches!(url.scheme(), "unix" | "https" | "http" | "wss" | "ws" | "ssh"),
            "unsupported server scheme"
        );
        ensure!(
            (url.username().is_empty() || url.scheme() == "ssh") && url.password().is_none(),
            "login-server account selection is not implemented; URL credentials are not accepted"
        );
        ensure!(
            url.query().is_none() && url.fragment().is_none(),
            "server URL must not contain a query or fragment"
        );
        if matches!(url.scheme(), "http" | "ws") {
            ensure!(matches!(url.host_str(), Some("127.0.0.1" | "[::1]")),
                "Cleartext Rex connections require a numeric loopback address. Use HTTPS, WSS, or SSH for remote hosts.");
        }
        if url.scheme() == "unix" {
            ensure!(
                url.host_str().is_none() && !url.path().is_empty(),
                "use unix:///absolute/socket/path"
            );
        } else if url.scheme() == "ssh" {
            ensure!(url.host_str().is_some() && !url.username().is_empty(), "SSH requires a host and username");
        } else {
            ensure!(
                url.host_str().is_some() && matches!(url.path(), "" | "/"),
                "network URL must name a server root"
            );
        }
        ensure!(!timeout.is_zero(), "timeout must be positive");
        Ok(Self { url, timeout,
            #[cfg(target_os = "android")]
            probe_options: None,
        })
    }

    #[cfg(target_os = "android")]
    pub fn with_probe_options(mut self, built_in: bool, key: &str) -> Self {
        self.probe_options = Some(serde_json::json!({"builtin":built_in,"key":key}).to_string());
        self
    }

    pub(crate) fn address(&self)->&str { self.url.as_str() }

    pub async fn open(&self, path: &str, protocol: &str) -> Result<Ws> {
        self.open_stream(path,protocol,false).await
    }

    /// Upgrade while the control connection reserves the stream. Keep the ticket
    /// error distinct so callers can handle server capability and ownership errors.
    pub async fn reserve_stream<T>(&self, protocol: &str, large_upload: bool,
        reservation: impl Future<Output=Result<T>>) -> Result<(T,Result<Ws>)> {
        let upgrade=||self.open_stream("/api/data",protocol,large_upload);
        let (ticket,socket)=tokio::try_join!(reservation,async {Ok(upgrade().await)})?;
        // Some Rex versions require an outstanding ticket before the upgrade.
        let socket=match socket {
            Err(error) if matches!(error.downcast_ref::<tungstenite::Error>(),
                Some(tungstenite::Error::Http(response)) if matches!(response.status().as_u16(),409|425)) => upgrade().await,
            other => other,
        };
        Ok((ticket,socket))
    }

    pub(crate) async fn open_stream(&self,path:&str,protocol:&str,large_upload:bool) -> Result<Ws> {
        #[cfg(not(target_os="android"))]
        let _=large_upload;
        let unix = self.url.scheme() == "unix";
        let ssh = self.url.scheme() == "ssh";
        let mut url = if unix || ssh {
            Url::parse("ws://localhost")?
        } else {
            self.url.clone()
        };
        if !unix && !ssh {
            let scheme = match url.scheme() {
                "https" => "wss",
                "http" => "ws",
                s => s,
            };
            let scheme = scheme.to_owned();
            url.set_scheme(&scheme)
                .map_err(|_| anyhow::anyhow!("invalid WebSocket scheme"))?;
        }
        url.set_path(path);
        let mut request = url.as_str().into_client_request()?;
        request
            .headers_mut()
            .insert("Sec-WebSocket-Protocol", protocol.parse()?);
        // No identity headers, compression, cookies, redirects, or TLS bypasses.
        let config = WebSocketConfig::default()
            .max_message_size(Some(MAX_MESSAGE))
            .max_frame_size(Some(MAX_MESSAGE));
        let operation = async {
            let (socket, response): (Ws, _) = if unix {
                #[cfg(unix)]
                {
                    let path = percent_decode_str(self.url.path())
                        .decode_utf8()
                        .context("socket path isn't UTF-8")?;
                    let stream = tokio::net::UnixStream::connect(path.as_ref())
                        .await
                        .context("connect Unix socket")?;
                    let (ws, response) =
                        client_async_with_config(request, stream, Some(config)).await?;
                    (Box::new(ws), response)
                }
                #[cfg(not(unix))]
                {
                    bail!("Unix sockets are unsupported on this platform");
                }
            } else {
                #[cfg(target_os="android")]
                {
                    trait ByteStream: tokio::io::AsyncRead+tokio::io::AsyncWrite+Unpin+Send {}
                    impl<T:tokio::io::AsyncRead+tokio::io::AsyncWrite+Unpin+Send> ByteStream for T {}
                    let route=crate::network::route(self.address())?;
                    let draft=self.probe_options.is_some();
                    let connector=tls_connector(&self.url,route & !2,draft);
                    let stream:Box<dyn ByteStream>=if ssh || route & 1 != 0 || draft {
                        let purpose=if large_upload {2} else if protocol==TERMINAL {1} else {0};
                        Box::new(crate::network::connect(self.url.to_string(),self.timeout,self.probe_options.clone(),purpose).await?)
                    } else {
                        let host=self.url.host_str().context("missing server host")?.trim_matches(['[',']']);
                        let port=self.url.port_or_known_default().context("missing server port")?;
                        let tcp=tokio::net::TcpStream::connect((host,port)).await?;
                        tcp.set_nodelay(true)?;
                        if route & 2 != 0 {
                            socket2::SockRef::from(&tcp).set_tcp_keepalive(&socket2::TcpKeepalive::new()
                                .with_time(Duration::from_secs(20)).with_interval(Duration::from_secs(15)).with_retries(9))?;
                        }
                        Box::new(tcp)
                    };
                    let (ws,response)=tokio_tungstenite::client_async_tls_with_config(request,stream,Some(config),connector).await?;
                    (Box::new(ws),response)
                }
                #[cfg(not(target_os="android"))]
                {
                    ensure!(!ssh,"SSH transport is available in the Android app");
                    let connector=tls_connector(&self.url,0,false);
                    let (ws,response)=tokio_tungstenite::connect_async_tls_with_config(request,Some(config),true,connector)
                        .await.context("direct WebSocket connection (check Tailscale and the existing listener)")?;
                    (Box::new(ws),response)
                }
            };
            ensure!(
                response
                    .headers()
                    .get("Sec-WebSocket-Protocol")
                    .and_then(|h| h.to_str().ok())
                    == Some(protocol),
                "server did not negotiate {protocol}"
            );
            Ok(socket)
        };
        tokio::time::timeout(self.timeout, operation)
            .await
            .context("connection timeout")?
    }
}

/// Read application frames while servicing automatic WebSocket pong/close replies.
pub async fn receive(ws: &mut Ws) -> Result<Message> {
    use futures_util::{SinkExt, StreamExt};
    loop {
        let frame = ws.next().await.context("WebSocket ended")??;
        match frame {
            Message::Ping(_) | Message::Pong(_) => ws.flush().await?,
            Message::Close(close) => {
                let _ = ws.flush().await;
                bail!("WebSocket closed: {close:?}");
            }
            Message::Frame(_) => continue,
            frame => return Ok(frame),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn tls_tickets_are_scoped_to_route_and_server() {
        let config=|host,route,draft|match tls_connector(&Url::parse(host).unwrap(),route,draft) {
            Some(Connector::Rustls(c))=>c,_=>panic!("missing TLS connector")
        };
        let server="https://first.test";
        let first=config(server,1,false);
        assert!(std::sync::Arc::ptr_eq(&first,&config(server,1,false)));
        for other in [config(server,5,false),config("https://other.test",1,false),config(server,1,true)] {
            assert!(!std::sync::Arc::ptr_eq(&first,&other));
        }
    }
    #[test]
    fn explicit_endpoints_only() {
        for url in [
            "unix:///tmp/a%20b.sock",
            "https://rex.example.ts.net",
            "http://127.0.0.1:7297",
        ] {
            assert!(Endpoint::new(url, Duration::from_secs(3)).is_ok());
        }
        for url in [
            "host-label",
            "https://user@rex",
            "https://rex/path",
            "https://rex/?token=secret",
            "ftp://rex",
            "http://100.100.1.2:7297",
            "ws://rex.example",
        ] {
            assert!(Endpoint::new(url, Duration::from_secs(3)).is_err());
        }
    }
}
