//! A metadata reader belongs to one actor, attachment and connection generation.
use concertina_core::control::Control;
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::sync::oneshot;

type Claim = oneshot::Sender<oneshot::Sender<Control>>;

#[derive(Clone, Default)]
pub(crate) struct ReaderCache(Arc<Mutex<Option<(String, Claim)>>>);

impl ReaderCache {
    pub async fn take(&self, attachment: &str) -> Option<Control> {
        let (scope, claim) = self.0.lock().ok()?.take()?;
        if scope != attachment {
            return None;
        }
        let (tx, rx) = oneshot::channel();
        claim.send(tx).ok()?;
        rx.await.ok()
    }

    pub fn park(&self, attachment: String, mut control: Control) {
        control.drain_events();
        let (tx, mut claim) = oneshot::channel::<oneshot::Sender<Control>>();
        *self.0.lock().unwrap() = Some((attachment, tx));
        tokio::spawn(async move {
            // Allow the next minute's fallback scan to reuse the attachment.
            let expiry = tokio::time::sleep(Duration::from_secs(75));
            tokio::pin!(expiry);
            loop {
                tokio::select! {
                    biased;
                    requested = &mut claim => {
                        if let Ok(reply) = requested { let _ = reply.send(control); }
                        return;
                    }
                    _ = &mut expiry => return,
                    message = control.next_message() => {
                        if message.is_err() { return; }
                    }
                }
            }
        });
    }
}
