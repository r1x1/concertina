mod activity;
mod client_requests;
mod inspection;
mod blocks;
mod discovery;
mod metadata;
mod metadata_reader;
mod progress;
mod engine;
mod shell_directory;
mod updates;
mod job_status;
mod uploads;
mod files;
mod forwards;
mod ports;
mod mirror;
use engine::Session;
use jni::{
    JNIEnv,
    objects::{JClass, JString},
    sys::{jbyteArray, jint, jlong, jstring},
};
use std::{
    collections::HashMap,
    sync::{
        Mutex, OnceLock,
        atomic::{AtomicU64, Ordering},
    },
};

static SESSIONS: OnceLock<Mutex<HashMap<u64, Session>>> = OnceLock::new();
static NEXT: AtomicU64 = AtomicU64::new(1);
fn sessions() -> &'static Mutex<HashMap<u64, Session>> {
    SESSIONS.get_or_init(|| Mutex::new(HashMap::new()))
}
fn string(env: &mut JNIEnv, value: String) -> jstring {
    env.new_string(value)
        .map(JString::into_raw)
        .unwrap_or(std::ptr::null_mut())
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_r1x1_concertina_NativeBridge_create(
    mut env: JNIEnv,
    _class: JClass,
) -> jlong {
    let result = std::panic::catch_unwind(|| -> anyhow::Result<u64> {
        let session = Session::spawn()?;
        let id = NEXT.fetch_add(1, Ordering::Relaxed);
        sessions()
            .lock()
            .map_err(|_| anyhow::anyhow!("session registry unavailable"))?
            .insert(id, session);
        Ok(id)
    });
    match result {
        Ok(Ok(id)) => id as jlong,
        _ => {
            let _ = env.throw_new(
                "java/lang/IllegalStateException",
                "Could not start terminal worker",
            );
            0
        }
    }
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_r1x1_concertina_NativeBridge_command(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    request: JString,
) -> jstring {
    let result =
        std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| -> anyhow::Result<()> {
            let request: String = env.get_string(&request)?.into();
            let value = serde_json::from_str(&request)?;
            let sessions = sessions()
                .lock()
                .map_err(|_| anyhow::anyhow!("session registry unavailable"))?;
            sessions
                .get(&(handle as u64))
                .ok_or_else(|| anyhow::anyhow!("terminal session is closed"))?
                .command(value)
        }));
    let message = match result {
        Ok(Ok(())) => String::new(),
        Ok(Err(e)) => e.to_string(),
        Err(_) => "Native command failed".into(),
    };
    string(&mut env, message)
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_r1x1_concertina_NativeBridge_poll(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    after: jlong,
) -> jstring {
    let result = std::panic::catch_unwind(|| -> anyhow::Result<String> {
        let sessions = sessions()
            .lock()
            .map_err(|_| anyhow::anyhow!("session registry unavailable"))?;
        sessions
            .get(&(handle as u64))
            .ok_or_else(|| anyhow::anyhow!("terminal session is closed"))?
            .poll(after.max(0) as u64)
    });
    string(
        &mut env,
        match result {
            Ok(Ok(value)) => value,
            _ => String::new(),
        },
    )
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_r1x1_concertina_NativeBridge_destroy(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    let _ = std::panic::catch_unwind(|| {
        if let Ok(mut sessions) = sessions().lock() {
            sessions.remove(&(handle as u64));
        }
    });
}

/// Wait without holding the handle registry lock. Destroy wakes pending readers.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_r1x1_concertina_NativeBridge_awaitUpdate(
    _env: JNIEnv, _class: JClass, handle: jlong, after: jlong, timeout_ms: jlong,
) -> jlong {
    std::panic::catch_unwind(|| {
        let notifier=sessions().lock().ok().and_then(|s|s.get(&(handle as u64)).map(|s|s.updates.clone()));
        notifier.map_or(-1,|n|n.wait(after.max(0) as u64,timeout_ms.clamp(0,1000) as u64))
    }).unwrap_or(-1)
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_r1x1_concertina_NativeBridge_readUpdate(
    mut env: JNIEnv, _class: JClass, handle: jlong, after: jlong,
) -> jbyteArray {
    let result=std::panic::catch_unwind(|| -> anyhow::Result<Vec<u8>> {
        let shared=sessions().lock().map_err(|_|anyhow::anyhow!("registry unavailable"))?
            .get(&(handle as u64)).map(|s|s.shared.clone()).ok_or_else(||anyhow::anyhow!("closed"))?;
        let mut state=shared.lock().map_err(|_|anyhow::anyhow!("state unavailable"))?;
        Ok(updates::encode(&mut state,after.max(0) as u64))
    });
    match result {Ok(Ok(bytes))=>env.byte_array_from_slice(&bytes).map(|a|a.into_raw()).unwrap_or(std::ptr::null_mut()),
        _=>{let _=env.throw_new("java/lang/IllegalStateException","Native update failed");std::ptr::null_mut()}}
}

mod input_queue;

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_r1x1_concertina_NativeBridge_uploadBatchCreate(_env:JNIEnv,_class:JClass)->jlong {
    std::panic::catch_unwind(uploads::begin_batch).ok().and_then(Result::ok).unwrap_or(0) as jlong
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_r1x1_concertina_NativeBridge_uploadBatchDestroy(_env:JNIEnv,_class:JClass,id:jlong) {
    let _=std::panic::catch_unwind(||uploads::end_batch(id as u64));
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_r1x1_concertina_NativeBridge_transferAwait(mut env:JNIEnv,_class:JClass,id:jlong,after:jlong)->jstring {
    let value=std::panic::catch_unwind(||uploads::wait(id as u64,after as u64)).unwrap_or_else(|_|serde_json::json!({"phase":"failed"}));
    string(&mut env,value.to_string())
}


#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_r1x1_concertina_NativeBridge_uploadCreate(
    mut env: JNIEnv,
    _class: JClass,
    request: JString,
    fd: jint,
) -> jlong {
    create_file_transfer(&mut env, request, false, fd)
}
fn create_file_transfer(env: &mut JNIEnv, request: JString, receiving: bool, fd: jint) -> jlong {
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| -> anyhow::Result<u64> {
        let request: String = env.get_string(&request)?.into();
        let document = if fd < 0 {
            None
        } else {
            // SAFETY: Kotlin holds the ParcelFileDescriptor open across this call.
            // Duplicate it synchronously so the worker owns its lifetime on cancellation.
            let borrowed = unsafe { std::os::fd::BorrowedFd::borrow_raw(fd) };
            Some(std::fs::File::from(borrowed.try_clone_to_owned()?))
        };
        uploads::create(serde_json::from_str(&request)?, receiving, document)
    }));
    match result {
        Ok(Ok(id))=>id as jlong,
        _=>{let _=env.throw_new("java/lang/IllegalStateException",if receiving {"Could not start file download"} else {"Could not start file upload"});0}
    }
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_r1x1_concertina_NativeBridge_uploadPoll(mut env:JNIEnv,_class:JClass,handle:jlong)->jstring {
    string(&mut env,uploads::poll(handle as u64).to_string())
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_r1x1_concertina_NativeBridge_uploadDestroy(_env:JNIEnv,_class:JClass,handle:jlong) {uploads::destroy(handle as u64);}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_r1x1_concertina_NativeBridge_downloadCreate(
    mut env: JNIEnv,
    _class: JClass,
    request: JString,
    fd: jint,
) -> jlong {
    create_file_transfer(&mut env, request, true, fd)
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_r1x1_concertina_NativeBridge_downloadPoll(mut env:JNIEnv,_class:JClass,handle:jlong)->jstring {
    string(&mut env,uploads::poll(handle as u64).to_string())
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_r1x1_concertina_NativeBridge_downloadDestroy(_env:JNIEnv,_class:JClass,handle:jlong) {uploads::destroy(handle as u64);}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_r1x1_concertina_NativeBridge_forwardCreate(mut env: JNIEnv, _class: JClass, request: JString) -> jlong {
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| -> anyhow::Result<u64> {
        let request: String = env.get_string(&request)?.into();
        forwards::create(serde_json::from_str(&request)?)
    }));
    match result {
        Ok(Ok(id)) => id as jlong,
        error => {
            let message = match error {Ok(Err(e))=>e.to_string(),_=>"Could not start forward".into()};
            let _=env.throw_new("java/lang/IllegalStateException",message);
            0
        }
    }
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_r1x1_concertina_NativeBridge_forwardPoll(mut env: JNIEnv, _class: JClass, id: jlong) -> jstring {
    let value = std::panic::catch_unwind(||forwards::poll(id as u64)).unwrap_or_else(|_|serde_json::json!({"phase":"failed"}));
    string(&mut env,value.to_string())
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_r1x1_concertina_NativeBridge_forwardAwait(mut env: JNIEnv,_class:JClass,id:jlong,after:jlong)->jstring {
    let value=std::panic::catch_unwind(||forwards::wait(id as u64,after as u64)).unwrap_or_else(|_|serde_json::json!({"phase":"failed"}));
    string(&mut env,value.to_string())
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_r1x1_concertina_NativeBridge_forwardDestroy(_env: JNIEnv, _class: JClass, id: jlong) {
    let _=std::panic::catch_unwind(||forwards::destroy(id as u64));
}

#[cfg(target_os = "android")]
static KEY_BRIDGE: OnceLock<(jni::JavaVM, jni::objects::GlobalRef)> = OnceLock::new();

#[cfg(target_os = "android")]
extern "C" fn prompts_changed(kind: std::ffi::c_int) {
    if let Some((vm,bridge))=KEY_BRIDGE.get() && let Ok(mut env)=vm.attach_current_thread() {
        let class: &JClass=bridge.as_obj().into();
        let method=if kind==1 {"tailStateChanged"} else {"networkPromptsChanged"};
        if env.call_static_method(class,method,"()V",&[]).is_err() {
            let _=env.exception_clear();
        }
    }
}

#[cfg(target_os = "android")]
fn connection_key(endpoint: &str) -> anyhow::Result<String> {
    let (vm, bridge) = KEY_BRIDGE.get().ok_or_else(|| anyhow::anyhow!("SSH key provider unavailable"))?;
    let mut env = vm.attach_current_thread()?;
    let argument = env.new_string(endpoint)?;
    let class: &JClass = bridge.as_obj().into();
    let result = env.call_static_method(class, "connectionKey", "(Ljava/lang/String;)Ljava/lang/String;", &[(&argument).into()]);
    if result.is_err() && env.exception_check()? {
        env.exception_clear()?;
        anyhow::bail!("Could not unlock the assigned SSH key");
    }
    let key = JString::from(result?.l()?);
    Ok(env.get_string(&key)?.into())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_r1x1_concertina_NativeBridge_networkCommand(mut env: JNIEnv, _class: JClass, request: JString) -> jstring {
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| -> anyhow::Result<String> {
        let request: String = env.get_string(&request)?.into();
        #[cfg(target_os = "android")]
        {
            if KEY_BRIDGE.get().is_none() {
                let _ = KEY_BRIDGE.set((env.get_java_vm()?, env.new_global_ref(&_class)?));
                unsafe { concertina_core::network::rexnet_set_prompt_callback(prompts_changed); }
            }
            let _ = concertina_core::network::CONNECTION_KEY.set(connection_key);
            return concertina_core::network::command(&request);
        }
        #[cfg(not(target_os = "android"))]
        { let _ = request; anyhow::bail!("Android networking bridge is unavailable on this platform") }
    }));
    let response = match result {Ok(Ok(v))=>v,Ok(Err(e))=>serde_json::json!({"error":e.to_string()}).to_string(),Err(_)=>"{\"error\":\"Network command failed\"}".into()};
    string(&mut env,response)
}


static PROBES: std::sync::LazyLock<Mutex<HashMap<u64,tokio::sync::watch::Sender<bool>>>>=std::sync::LazyLock::new(Mutex::default);

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_r1x1_concertina_NativeBridge_createProbe(_env:JNIEnv,_class:JClass)->jlong {
    let id=NEXT.fetch_add(1,Ordering::Relaxed);
    PROBES.lock().unwrap_or_else(|e|e.into_inner()).insert(id,tokio::sync::watch::channel(false).0);
    id as jlong
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_r1x1_concertina_NativeBridge_cancelProbe(_env:JNIEnv,_class:JClass,id:jlong) {
    if let Some(signal)=PROBES.lock().unwrap_or_else(|e|e.into_inner()).remove(&(id as u64)) {signal.send_replace(true);}
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_r1x1_concertina_NativeBridge_probeServer(
    mut env: JNIEnv, _class: JClass, id: jlong, endpoint: JString, built_in: jni::sys::jboolean, key: JString,
) -> jstring {
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| -> anyhow::Result<serde_json::Value> {
        let mut cancelled=PROBES.lock().unwrap_or_else(|e|e.into_inner()).get(&(id as u64))
            .ok_or_else(||anyhow::anyhow!("Probe cancelled"))?.subscribe();
        let endpoint: String = env.get_string(&endpoint)?.into();
        let key: String = env.get_string(&key)?.into();
        use std::time::Duration;
        let endpoint = concertina_core::transport::Endpoint::new(&endpoint, Duration::from_secs(4))?;
        #[cfg(target_os = "android")]
        let endpoint = endpoint.with_probe_options(built_in != 0, &key);
        #[cfg(not(target_os = "android"))]
        let _ = (built_in, key);
        let runtime = tokio::runtime::Builder::new_current_thread().enable_all().build()?;
        let result = runtime.block_on(async {
            tokio::select! {biased;
            _=cancelled.changed()=>anyhow::bail!("Probe cancelled"),
            result=tokio::time::timeout(Duration::from_secs(5), async {
                let mut control = concertina_core::control::Control::connect(endpoint, None, Default::default()).await?;
                let version = control.call("server.version", serde_json::json!({})).await?;
                Ok::<_, anyhow::Error>(version)
            })=>result?,
            }
        });
        runtime.shutdown_background();
        result
    }));
    let response = match result {
        Ok(Ok(version)) => engine::ServerVersion::from_reply(&version).metadata(),
        Ok(Err(error)) => serde_json::json!({"error":format!("{error:#}")}),
        Err(_) => serde_json::json!({"error":"Connection check failed"}),
    };
    string(&mut env,response.to_string())
}
