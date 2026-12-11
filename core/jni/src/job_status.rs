use serde_json::{Value, json};
use std::sync::{Condvar, Mutex};

pub struct JobStatus {
    value: Mutex<Value>,
    ready: Condvar,
}
impl JobStatus {
    pub fn new(mut initial: Value) -> Self {
        initial["revision"] = json!(1);
        Self {
            value: Mutex::new(initial),
            ready: Condvar::new(),
        }
    }
    pub fn set(&self, mut next: Value) {
        let mut value = self.value.lock().unwrap();
        let revision = value["revision"].as_u64().unwrap();
        next["revision"] = json!(revision);
        if *value != next {
            next["revision"] = json!(revision + 1);
            *value = next;
            self.ready.notify_all();
        }
    }
    pub fn wait(&self, after: u64) -> Value {
        let value = self.value.lock().unwrap();
        self.ready
            .wait_while(value, |v| v["revision"].as_u64() == Some(after))
            .unwrap()
            .clone()
    }
    pub fn close(&self) {
        self.set(json!({"phase":"failed","error":"Job closed"}));
    }
}
