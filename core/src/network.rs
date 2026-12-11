//! Android's embedded Go transport exposes connected byte streams as owned FDs.
use anyhow::{Result, Context};
use std::{ffi::{CString,CStr,c_char,c_int,c_void}, sync::OnceLock, os::fd::FromRawFd};

pub static CONNECTION_KEY: OnceLock<fn(&str) -> Result<String>> = OnceLock::new();
unsafe extern "C" {
    pub fn rexnet_set_prompt_callback(callback: extern "C" fn(c_int));
    fn rexnet_command(request: *const c_char) -> *mut c_char;
    fn rexnet_route(endpoint: *const c_char) -> u64;
    fn rexnet_begin_dial(milliseconds: c_int) -> u64;
    fn rexnet_cancel_dial(id: u64);
    fn rexnet_dial(id: u64, endpoint: *const c_char, key: *const c_char, purpose: c_int, error: *mut *mut c_char) -> c_int;
    fn rexnet_probe_dial(id: u64, endpoint: *const c_char, options: *const c_char, error: *mut *mut c_char) -> c_int;
    fn rexnet_free(pointer: *mut c_void);
}
pub fn route(endpoint: &str) -> Result<u64> {
    let endpoint=CString::new(endpoint)?;
    Ok(unsafe {rexnet_route(endpoint.as_ptr())})
}
struct Dial(u64);
impl Drop for Dial {
    fn drop(&mut self) {unsafe {rexnet_cancel_dial(self.0)}}
}
pub fn command(request: &str) -> Result<String> {
    let input=CString::new(request)?;
    let pointer=unsafe {rexnet_command(input.as_ptr())};
    anyhow::ensure!(!pointer.is_null(),"Native network response missing");
    let response=unsafe {CStr::from_ptr(pointer).to_string_lossy().into_owned()};
    unsafe {rexnet_free(pointer.cast())};
    Ok(response)
}
pub async fn connect(endpoint: String, timeout: std::time::Duration, probe_options: Option<String>, purpose: c_int) -> Result<tokio::net::UnixStream> {
    let dial=Dial(unsafe {rexnet_begin_dial(timeout.as_millis().min(c_int::MAX as u128) as c_int)});
    let id=dial.0;
    let socket=tokio::task::spawn_blocking(move || -> Result<std::os::unix::net::UnixStream> {
        let endpoint=CString::new(endpoint)?;
        let mut error=std::ptr::null_mut();
        let descriptor=if let Some(options)=probe_options {
            let options=CString::new(options)?;
            unsafe {rexnet_probe_dial(id,endpoint.as_ptr(),options.as_ptr(),&mut error)}
        } else {
            let descriptor=unsafe {rexnet_dial(id,endpoint.as_ptr(),std::ptr::null(),purpose,&mut error)};
            if descriptor == -2 {
                let key=CONNECTION_KEY.get().context("SSH key provider is unavailable")?(endpoint.to_str()?)?;
                let key=CString::new(key)?;
                unsafe {rexnet_dial(id,endpoint.as_ptr(),key.as_ptr(),purpose,&mut error)}
            } else {descriptor}
        };
        if descriptor<0 {
            let message=if error.is_null() {"Connection failed".into()} else {
                let text=unsafe {CStr::from_ptr(error).to_string_lossy().into_owned()};
                unsafe {rexnet_free(error.cast())};text
            };
            anyhow::bail!("{message}");
        }
        let socket=unsafe {std::os::unix::net::UnixStream::from_raw_fd(descriptor)};
        socket.set_nonblocking(true)?;
        Ok(socket)
    }).await.context("Network worker stopped")??;
    Ok(tokio::net::UnixStream::from_std(socket)?)
}
