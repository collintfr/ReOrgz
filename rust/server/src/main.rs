//! Runs Thoughty on your own server. It keeps a copy of your notes from Git, talks to the model, and
//! commits only what you approve in the app.

mod calendars;
mod check;
mod config;
mod files;
mod mail;
mod model;
mod notes;
mod runner;
mod setup;
#[cfg(test)]
mod tests;
mod web;

use std::path::PathBuf;
use std::process::ExitCode;

use anyhow::{Context, Result};
use clap::{Parser, Subcommand};
use tokio::net::TcpListener;
use tokio::signal::unix::{SignalKind, signal};

use crate::config::Config;
use crate::runner::Runner;

/// Runs Thoughty, the agent of ReOrgz, on your own server.
#[derive(Parser)]
#[command(version)]
struct Cli {
    #[command(subcommand)]
    does: Does,
}

#[derive(Subcommand)]
enum Does {
    /// Ask for each setting, try it and save it
    Setup { settings: Option<PathBuf> },
    /// Try the settings, and say what to fix
    Check { settings: Option<PathBuf> },
    /// Show a QR code that connects the app
    Pair {
        settings: Option<PathBuf>,
        /// The address for the app, if it differs from the one in the settings
        #[arg(long)]
        address: Option<String>,
    },
    /// Run the server
    Run { settings: Option<PathBuf> },
}

fn file(given: Option<PathBuf>) -> Result<PathBuf> {
    given.map_or_else(setup::usual_file, Ok)
}

#[tokio::main]
async fn main() -> Result<ExitCode> {
    match Cli::parse().does {
        Does::Setup { settings } => setup::run(&file(settings)?).await?,
        Does::Check { settings } => {
            if !check::all(&Config::read(&file(settings)?)?).await {
                return Ok(ExitCode::FAILURE);
            }
        }
        Does::Pair { settings, address } => println!("{}", check::pair(&Config::read(&file(settings)?)?, address)?),
        Does::Run { settings } => run(&Config::read(&file(settings)?)?).await?,
    }
    Ok(ExitCode::SUCCESS)
}

async fn run(config: &Config) -> Result<()> {
    tracing_subscriber::fmt().with_ansi(false).with_writer(std::io::stderr).init();
    let token = config.token()?;
    let runner = Runner::start(config).await?;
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
