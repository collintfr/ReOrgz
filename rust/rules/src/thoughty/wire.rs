//! Turns messages into the OpenAI chat format and back. Most services and local servers accept it.

use std::collections::BTreeMap;
use std::fmt::Write;

use itertools::Itertools;
use orgzly::text::{is_blank, pattern, trim};
use regex::Captures;
use serde::{Deserialize, Serialize};
use serde_json::{Map, Value, json};

use super::About;
use super::tools::{self, LOOK, TOOLS};

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize, strum::Display)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
#[strum(serialize_all = "lowercase")]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum Role {
    User,
    Assistant,
    Tool,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct ToolCall {
    pub id: String,
    pub name: String,
    pub arguments: String,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Message {
    pub role: Role,
    pub text: String,
    #[serde(default)]
    pub calls: Vec<ToolCall>,
    #[serde(default)]
    pub call_id: Option<String>,
    /// Hidden messages guide the model but don't show in the chat.
    #[serde(default)]
    pub hidden: bool,
    /// What the model thought before it answered. It goes to the screen, never back to the model.
    #[serde(default)]
    pub reasoning: String,
    /// The first message of a turn. Long chats get cut only here.
    #[serde(default)]
    pub starts: bool,
    /// What the user asked about, for the screen. The model gets it in a hidden message.
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub about: Vec<About>,
}

impl Message {
    pub fn new(role: Role, text: impl Into<String>) -> Message {
        Message { role, text: text.into(), calls: Vec::new(), call_id: None, hidden: false, reasoning: String::new(), starts: false, about: Vec::new() }
    }

    pub fn hidden(text: impl Into<String>) -> Message {
        Message { hidden: true, ..Message::new(Role::User, text) }
    }
}

/// `tokens` is the size of the request, as the server counts it, or 0 if it doesn't say.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct Reply {
    pub text: String,
    pub calls: Vec<ToolCall>,
    pub reasoning: String,
    pub tokens: i32,
    /// What the server did for the calls to [`super::tools::OUTSIDE`], by the id of the call.
    pub outside: BTreeMap<String, String>,
}

/// The text of a value. A number or true also counts, because models mix them up with text.
pub(super) fn text(value: &Value) -> Option<String> {
    match value {
        Value::String(text) => Some(text.clone()),
        Value::Number(_) | Value::Bool(_) => Some(value.to_string()),
        _ => None,
    }
}

/// The arguments of a tool call, if they are a JSON object.
pub(super) fn object(source: &str) -> Option<Map<String, Value>> {
    serde_json::from_str(source).ok()
}

/// Which tools the model gets, and how.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Tools {
    /// False for models that can't call tools. They get the list in the instructions, and answer with a JSON block.
    pub native: bool,
    /// Only the tools that look something up, and none that suggest or send anything.
    pub only_look: bool,
    /// No tools at all, for a short question.
    pub none: bool,
}

impl Tools {
    pub fn of(native: bool) -> Tools {
        Tools { native, only_look: false, none: false }
    }

    pub fn look(native: bool) -> Tools {
        Tools { only_look: true, ..Tools::of(native) }
    }

    pub fn none() -> Tools {
        Tools { none: true, ..Tools::of(true) }
    }

    fn all(self) -> impl Iterator<Item = &'static tools::Tool> {
        TOOLS.iter().filter(move |t| !self.only_look || LOOK.contains(&t.name))
    }
}

/// `count` asks a streaming server for the number of tokens.
pub fn request(model: &str, system: &str, messages: &[Message], tools: Tools, stream: bool, count: bool) -> String {
    let native_tools = tools.native;
    let mut body = Map::new();
    body.insert("model".to_owned(), model.into());
    if stream {
        body.insert("stream".to_owned(), true.into());
        if count {
            body.insert("stream_options".to_owned(), json!({ "include_usage": true }));
        }
    }
    let system = if native_tools { system.to_owned() } else { format!("{system}\n\n{}", text_tool_guide(tools)) };
    let first = json!({ "role": "system", "content": system });
    body.insert("messages".to_owned(), std::iter::once(first).chain(messages.iter().map(|m| message(m, native_tools))).collect());
    if native_tools && !tools.none {
        let tool = |t: &super::tools::Tool| json!({ "type": "function", "function": { "name": t.name, "description": t.about, "parameters": t.schema() } });
        body.insert("tools".to_owned(), tools.all().map(tool).collect());
    }
    Value::Object(body).to_string()
}

fn message(m: &Message, native_tools: bool) -> Value {
    if m.role == Role::Tool && !native_tools {
        return json!({ "role": "user", "content": format!("Tool result:\n{}", m.text) });
    }
    let mut content = m.text.clone();
    if !native_tools {
        for c in &m.calls {
            let _ = write!(content, "\n```json\n{{\"tool\": \"{}\", \"arguments\": {}}}\n```", c.name, c.arguments);
        }
    }
    let mut value = json!({ "role": m.role.to_string(), "content": content });
    if let Some(id) = &m.call_id {
        value["tool_call_id"] = id.as_str().into();
    }
    if native_tools && !m.calls.is_empty() {
        let call = |c: &ToolCall| json!({ "id": c.id, "type": "function", "function": { "name": c.name, "arguments": c.arguments } });
        value["tool_calls"] = m.calls.iter().map(call).collect();
    }
    value
}

fn text_tool_guide(tools: Tools) -> String {
    let mut guide = "To use a tool, reply with only this JSON block and nothing else:
```json
{\"tool\": \"tool_name\", \"arguments\": {}}
```
The next message gives you the result. When you finish, reply in plain text without a block.
Tools:
"
    .to_owned();
    for t in tools.all() {
        let param = |p: &tools::Param| format!("{}{}: {}", p.name, if p.required { " (required)" } else { "" }, p.about);
        let params = tools::or_none(t.params.iter().map(param).join("; "));
        let _ = writeln!(guide, "- {}: {} Arguments: {params}", t.name, t.about);
    }
    guide
}

/// Finds tool calls that a model wrote as text.
pub fn read_text_calls(said: &str, first_id: usize) -> Reply {
    pattern!(BLOCK, r"(?s)```(?:json)?{S}*(\{.*?\}){S}*```");
    let mut calls: Vec<ToolCall> = Vec::new();
    let mut read = |source: &str| {
        let Some(mut o) = object(source) else { return false };
        let Some(name) = o.get("tool").and_then(text).filter(|n| TOOLS.iter().any(|t| t.name == n)) else { return false };
        let arguments = o.remove("arguments").filter(Value::is_object).unwrap_or_else(|| json!({}));
        calls.push(ToolCall { id: format!("text-{}", first_id + calls.len()), name, arguments: arguments.to_string() });
        true
    };
    let rest = BLOCK.replace_all(said, |c: &Captures| if read(&c[1]) { String::new() } else { c[0].to_owned() });
    let found_none = rest == said;
    let is_call = found_none && trim(said).starts_with('{') && read(trim(said));
    let text = if is_call { String::new() } else { trim(&rest).to_owned() };
    Reply { text, calls, ..Reply::default() }
}

pattern!(
    /// Some servers leave the reasoning in the text, between these marks. The last part may still be coming.
    THINK,
    r"(?s)<think>(.*?)(?:</think>|\z)"
);

/// The text without any reasoning in it.
pub fn visible(text: &str) -> String {
    trim(&THINK.replace_all(text, "")).to_owned()
}

#[derive(Clone, Debug, Default)]
struct Partial {
    id: String,
    name: String,
    arguments: String,
}

/// Adds up the pieces of a streamed reply. Also accepts a reply that comes in one piece.
#[derive(Clone, Debug, Default)]
pub struct Collector {
    text: String,
    thoughts: String,
    calls: BTreeMap<i32, Partial>,
    tokens: i32,
    pub error: Option<String>,
}

fn number(value: &Value) -> Option<i32> {
    text(value)?.parse().ok()
}

impl Collector {
    /// The model's reasoning so far, if the server sends it.
    pub fn reasoning(&self) -> String {
        let inside = THINK.captures_iter(&self.text).filter_map(|c| c.get(1)).map(|m| m.as_str()).join("\n");
        trim(&(self.thoughts.clone() + &inside)).to_owned()
    }

    /// Takes one line from the server. Returns new text to show, if any.
    pub fn line(&mut self, line: &str) -> String {
        self.read(line).unwrap_or_default()
    }

    fn read(&mut self, line: &str) -> Option<String> {
        let line = trim(line);
        let o: Value = serde_json::from_str(trim(line.strip_prefix("data:").unwrap_or(line))).ok()?;
        self.error = error_in(&o).or(self.error.take());
        // This often comes last, in a line with no text.
        self.tokens = number(&o["usage"]["prompt_tokens"]).unwrap_or(self.tokens);
        let choice = &o["choices"][0];
        self.error = error_in(choice).or(self.error.take());
        let part = [&choice["delta"], &choice["message"]].into_iter().find(|p| p.is_object())?;
        for (i, call) in part["tool_calls"].as_array().into_iter().flatten().enumerate().filter(|c| c.1.is_object()) {
            let slot = self.calls.entry(number(&call["index"]).unwrap_or(i as i32)).or_default();
            slot.id = text(&call["id"]).unwrap_or_else(|| std::mem::take(&mut slot.id));
            let function = &call["function"];
            if slot.name.is_empty() {
                slot.name = text(&function["name"]).unwrap_or_default();
            }
            let arguments = &function["arguments"];
            slot.arguments += &if arguments.is_object() { arguments.to_string() } else { text(arguments).unwrap_or_default() };
        }
        self.thoughts += &text(&part["reasoning_content"]).or_else(|| text(&part["reasoning"])).unwrap_or_default();
        let added = text(&part["content"]).unwrap_or_default();
        self.text += &added;
        Some(added)
    }

    pub fn reply(&self, first_id: usize) -> Reply {
        let or = |text: &str, other: String| if is_blank(text) { other } else { text.to_owned() };
        let call = |(i, c): (usize, &Partial)| ToolCall {
            id: if c.id.is_empty() { format!("call-{}", first_id + i) } else { c.id.clone() },
            name: c.name.clone(),
            arguments: or(&c.arguments, "{}".to_owned()),
        };
        let calls: Vec<ToolCall> = self.calls.values().filter(|c| !c.name.is_empty()).enumerate().map(call).collect();
        let said = visible(&self.text);
        let reply = if calls.is_empty() { read_text_calls(&said, first_id) } else { Reply { text: said, calls, ..Reply::default() } };
        Reply { reasoning: self.reasoning(), tokens: self.tokens, ..reply }
    }
}

/// The error in an answer from the server, if there is one.
pub fn error_in(answer: &Value) -> Option<String> {
    let error = &answer["error"];
    if error.is_object() {
        return text(&error["metadata"]["raw"]).or_else(|| text(&error["message"])).or_else(|| Some(error.to_string()));
    }
    text(error)
}
