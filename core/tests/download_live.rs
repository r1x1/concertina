//! Use a disposable Rex server and terminal to check its real byte-stream framing.
use concertina_core::{
    download::{self, Request},
    files::LocalFile,
    transport::Endpoint,
    upload::Phase,
};
use std::{env, fs::File, io::Read, time::Duration};
use tokio::sync::oneshot;

#[tokio::test]
#[ignore = "requires a disposable Rex server and a fixture file"]
async fn downloads_file_from_a_rex_terminal() {
    let required = |key: &str| env::var(key).unwrap_or_else(|_| panic!("set {key}"));
    let endpoint =
        Endpoint::new(&required("REX_DOWNLOAD_SERVER"), Duration::from_secs(10)).unwrap();
    let session = required("REX_DOWNLOAD_SESSION");
    let block = required("REX_DOWNLOAD_BLOCK");
    let source = required("REX_DOWNLOAD_SOURCE");
    let mut fixture = File::open(&source).unwrap();
    let size = fixture.metadata().unwrap().len();
    let destination = required("REX_DOWNLOAD_DESTINATION");
    let reference = required("REX_DOWNLOAD_REFERENCE");
    let (_cancel, cancel) = oneshot::channel();
    let (phase, error) = download::download(
        Request {
            endpoint,
            session: &session,
            block: &block,
            route: "",
            source: &source,
            max_bytes: size,
            destination: LocalFile::Staged(destination.clone().into()),
            reference: &reference,
        },
        cancel,
        |_, _, _| {},
    )
    .await;
    assert_eq!(phase, Phase::Done, "{error}");
    let mut saved = File::open(destination).unwrap();
    assert_eq!(saved.metadata().unwrap().len(), size);
    let mut expected = [0; 64 * 1024];
    let mut actual = [0; 64 * 1024];
    loop {
        let count = fixture.read(&mut expected).unwrap();
        if count == 0 {
            break;
        }
        saved.read_exact(&mut actual[..count]).unwrap();
        assert_eq!(&actual[..count], &expected[..count]);
    }
}
