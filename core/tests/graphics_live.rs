//! Run only against a disposable Rex server selected by REX_TEST_SERVER.
use concertina_core::{
    control::{Control, Trace},
    data::Data,
    ghostty::Replica,
    transport::Endpoint,
};
use serde_json::json;
use std::time::Duration;
#[tokio::test(flavor = "current_thread")]
#[ignore = "requires an isolated Rex server"]
async fn inline_image_survives_reconnecting_to_the_real_rex_server() {
    let server = std::env::var("REX_TEST_SERVER").unwrap();
    let endpoint = Endpoint::new(&server, Duration::from_secs(10)).unwrap();
    let mut control = Control::connect(endpoint.clone(), None, Trace::default())
        .await
        .unwrap();
    let script = r#"import sys,time
input()
sys.stdout.write('\x1b_Ga=T,f=32,s=2,v=1,i=7,c=2,r=1;/wAA/wD/AP8=\x1b\\')
print('GRAPHICS_DONE',flush=True)
time.sleep(3600)
"#;
    let created=control.call("session.create",json!({"label":"concertina-kitty-test","initial_windows":[{"window_label":"Graphics","layout":{"type":"block","block":{"creator":"com.superlogical.terminal","flavor":"com.superlogical.terminal.shell","options":{"shell":"none","command":["/usr/bin/python3","-u","-c",script]}}}}]})).await.unwrap();
    let id = created["session_id"].as_str().unwrap();
    let block = created["initial_windows"][0]["block_ids"][0]
        .as_str()
        .unwrap();
    let result = async {
        control.attach(id).await?;
        control.call("session.own_block", json!({"session_id":id,"block_ids":[block],"mode":"take"})).await?;
        let mut data = Data::open(&endpoint, &mut control, id, block, Trace::default()).await?;
        let mut replica = Replica::new(data.nonce);
        let live = tokio::time::timeout(Duration::from_secs(12), async {
            // Trigger the image only once it can no longer be part of the initial snapshot.
            while !replica.snapshot_complete() {
                replica.feed(&data.read().await?)?;
            }
            control.terminal(id, block, "write", json!({"data":"\n"})).await?;
            loop {
                replica.feed(&data.read().await?)?;
                if replica.ready() {
                    let frame = replica.terminal()?.frame()?;
                    if frame.text().contains("GRAPHICS_DONE") {
                        break Ok::<_, anyhow::Error>(frame);
                    }
                }
            }
        })
        .await??;
        let pixels = [255, 0, 0, 255, 0, 255, 0, 255];
        anyhow::ensure!(
            live.images.iter().any(|p| p.image.id == 7 && *p.image.rgba == pixels),
            "inline image missing or corrupt on initial connection"
        );
        data.close().await?;
        let mut data = Data::open(&endpoint, &mut control, id, block, Trace::default()).await?;
        let mut restored = Replica::new(data.nonce);
        tokio::time::timeout(Duration::from_secs(12), async {
            while !restored.snapshot_complete() {
                restored.feed(&data.read().await?)?;
            }
            Ok::<_, anyhow::Error>(())
        })
        .await??;
        let frame = restored.terminal()?.frame()?;
        anyhow::ensure!(
            frame.images.iter().any(|p| p.image.id == 7 && *p.image.rgba == pixels),
            "inline image missing or corrupt after reconnect"
        );
        data.close().await?;
        Ok::<_, anyhow::Error>(())
    }
    .await;
    control
        .call("session.destroy", json!({"session_id":id}))
        .await
        .unwrap();
    control.close().await.unwrap();
    result.unwrap();
}
