use super::Request;
use anyhow::{Result, ensure};
use std::{io, net::SocketAddr, time::Duration};
use tokio::net::{TcpListener, TcpStream};

#[derive(Clone, Copy, Debug, Default, Eq, PartialEq)]
pub enum Lifetime {
    #[default]
    Saved,
    Browser,
    Callback,
}

impl Lifetime {
    pub(super) fn validate(self, request: &Request) -> Result<()> {
        if self != Self::Saved {
            ensure!(
                matches!(request.host.as_str(), "localhost" | "127.0.0.1" | "::1"),
                "Temporary forwards require a loopback destination"
            );
        }
        if self == Self::Callback {
            ensure!(
                request.port != 0 && request.local_port == request.port,
                "The callback requires the exact sign-in port"
            );
        }
        Ok(())
    }

    pub(super) async fn expiry(self) {
        match self {
            Self::Saved => std::future::pending::<()>().await,
            Self::Browser => tokio::time::sleep(Duration::from_secs(30 * 60)).await,
            Self::Callback => tokio::time::sleep(Duration::from_secs(5 * 60)).await,
        }
    }
}

pub(super) struct Listeners {
    primary: TcpListener,
    other: Option<TcpListener>,
}

impl Listeners {
    pub(super) async fn bind(host: &str, port: u16) -> io::Result<Self> {
        let ip = if host == "::1" { "::1" } else { "127.0.0.1" };
        let primary = TcpListener::bind((ip, port)).await?;
        // Browsers can resolve localhost in either order. Never send a callback
        // to an unrelated app that already holds the other loopback address.
        let other = if host == "localhost" {
            Some(TcpListener::bind(("::1", primary.local_addr()?.port())).await?)
        } else {
            None
        };
        Ok(Self { primary, other })
    }

    pub(super) fn local_addr(&self) -> io::Result<SocketAddr> {
        self.primary.local_addr()
    }

    pub(super) async fn accept(&self) -> io::Result<(TcpStream, SocketAddr)> {
        match &self.other {
            Some(other) => tokio::select! {
                accepted = self.primary.accept() => accepted,
                accepted = other.accept() => accepted,
            },
            None => self.primary.accept().await,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn localhost_must_own_both_addresses_or_release_both() {
        let Ok(conflict) = TcpListener::bind("[::1]:0").await else {
            return;
        };
        let port = conflict.local_addr().unwrap().port();
        assert!(Listeners::bind("localhost", port).await.is_err());
        drop(TcpListener::bind(("127.0.0.1", port)).await.unwrap());
        drop(conflict);
        let listeners = Listeners::bind("localhost", port).await.unwrap();
        for address in ["::1", "127.0.0.1"] {
            let client = TcpStream::connect((address, port)).await.unwrap();
            let (stream, peer) = listeners.accept().await.unwrap();
            assert_eq!(peer, client.local_addr().unwrap());
            assert!(stream.local_addr().unwrap().ip().is_loopback());
        }
    }
}
