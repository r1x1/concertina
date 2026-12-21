//! A selected terminal stream can fail while the control socket and its ownership are intact.
use super::*;

pub(super) struct StreamRecovery {
    target: Target,
    resume: bool,
    pub(super) task: Pin<Box<dyn Future<Output = Result<Data>>>>,
}

impl Actor {
    // A close can beat the session event on the independent control socket.
    // Keep the control connection and resolve the selection from its live view.
    pub(super) async fn handle_stream_error(&mut self, error: anyhow::Error) {
        if self.control.is_some() && !self.selected_block.is_empty()
            && error.downcast_ref::<RpcError>().is_some_and(|rpc| rpc.code == "block_unavailable") {
            self.refresh_after_stream_close(None).await;
            return;
        }
        if self.control.is_none() || self.selected_block.is_empty() || !selected_terminal_gone(&error) {
            self.recover(error);
            return;
        }
        self.commands.discard_input();
        let closed = (block_closed(&error) || error.downcast_ref::<RpcError>()
            .is_some_and(|rpc| rpc.method == "data.connect"))
            .then(|| self.selected_block.clone());
        self.refresh_after_stream_close(closed).await;
    }

    pub(super) async fn refresh_after_stream_close(&mut self, closed: Option<String>) {
        self.activity_full = true;
        if let Err(error) = self.refresh_close_view(closed).await {
            self.recover(error);
        }
    }

    pub(super) fn cancel_stream_recovery(&mut self) {
        self.stream_recovery = None;
        self.awaiting_snapshot = false;
        self.repaired_stream = false;
    }

    pub(super) fn restoring_stream(&self) -> bool {
        self.stream_recovery.is_some() || self.awaiting_snapshot
    }

    pub(super) fn drop_stale_recovery(&mut self) {
        if let Some(work) = &self.stream_recovery
            && (!self.visible || work.target != self.input_target())
        {
            self.cancel_stream_recovery();
            self.publish();
        }
    }

    pub(super) fn stream_failed(&mut self, error: anyhow::Error) {
        if !self.visible {
            self.data_resume = self.data.take().map(Data::disconnect);
            return;
        }
        // A second break before any output arrived must use ordinary backoff.
        if self.repaired_stream
            || !self.network_online
            || self.control.is_none()
            || self.replica.is_none()
            || self.phase != "connected"
        {
            self.recover(error);
            return;
        }
        let (Some(endpoint), Some(data)) = (self.endpoint.clone(), self.data.take()) else {
            self.recover(error);
            return;
        };
        let resume = data.disconnect();
        self.commands.discard_input();
        self.repaired_stream = true;
        self.stream_recovery = Some(StreamRecovery {
            target: self.input_target(),
            resume: true,
            task: Box::pin(async move { resume.connect(&endpoint).await }),
        });
        self.publish();
    }

    pub(super) async fn finish_stream_recovery(&mut self, result: Result<Data>) -> Result<()> {
        self.drop_stale_recovery();
        let Some(work) = self.stream_recovery.take() else {
            return Ok(());
        };
        match result {
            Err(error) if block_closed(&error) => return Err(error),
            Err(_) if work.resume => {
                // The normal control reader dispatches the ticket reply. Remain responsive
                // to pause, navigation, ownership changes and a failed control socket.
                let endpoint = self.endpoint.clone().context("no endpoint")?;
                let ticket = self.control.as_mut().context("not connected")?
                    .start_call("data.connect", json!({
                        "session_id":self.selected_session,"block_id":self.selected_block,
                        "data_ref_id":"terminal","subprotocol":concertina_core::transport::TERMINAL
                    })).await?;
                self.stream_recovery = Some(StreamRecovery {
                    target: work.target,
                    resume: false,
                    task: Box::pin(async move {
                        Data::open_ticket(&endpoint, ticket.receive().await?, Trace::default())
                            .await
                    }),
                });
            }
            Err(error) => return Err(error),
            Ok(data) => {
                if !work.resume {
                    self.replica = Some(Replica::new(data.nonce));
                    self.awaiting_snapshot = true;
                }
                self.data = Some(data);
                self.publish();
            }
        }
        Ok(())
    }
}
