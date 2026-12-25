//! Runs Thoughty on your own server. It keeps a copy of your notes from Git, talks to the model, and
//! commits only what you approve in the app.

mod config;
mod files;
mod model;
mod notes;
mod runner;
#[cfg(test)]
mod tests;
mod web;

use std::path::Path;

use anyhow::{Context, Result};
use tokio::net::TcpListener;
use tokio::signal::unix::{SignalKind, signal};

use crate::config::Config;
use crate::runner::Runner;

#[tokio::main]
async fn main() -> Result<()> {
    tracing_subscriber::fmt().with_ansi(false).with_writer(std::io::stderr).init();
    let file = std::env::args_os().nth(1).context("Name the settings file, such as: reorgz-server /etc/reorgz.toml")?;
    let config = Config::read(Path::new(&file))?;
    let token = config.token()?;
    let runner = Runner::start(&config).await?;
    let listener = TcpListener::bind(config.listen).await.with_context(|| format!("can't listen on {}", config.listen))?;
    tracing::info!("ready on {}", listener.local_addr()?);
    let mut stop = signal(SignalKind::terminate())?;
    tokio::spawn(runner.clone().keep_time());
    tokio::select! {
        result = axum::serve(listener, web::routes(runner.clone(), token)) => result?,
        _ = stop.recv() => {}
        _ = tokio::signal::ctrl_c() => {}
    }
    runner.finish().await;
    Ok(())
}
