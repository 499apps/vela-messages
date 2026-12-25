//! Loopback end-to-end tests for GSMA RCS Universal Profile 2.7 / 3.0.
//!
//! Spins up real in-process Tokio servers for ACS (HTTP), SIP/IMS (TCP),
//! MSRP (TCP), and HTTP File Transfer (HTTP) to validate the full protocol stack.

use std::sync::{Arc, Mutex};

use msg_domain::MessageTransport;
use msg_rcs::acs::{fetch_acs_config, AcsRequestParams, AcsSipTransport};
use msg_rcs::composing::{build_is_composing_xml, parse_is_composing_xml, ComposingState, IsComposing};
use msg_rcs::cpim::{CpimMessage, CpimReferenceType};
use msg_rcs::http_ft::{
    build_http_ft_xml, download_file_http, parse_http_ft_xml, upload_file_http, HttpFtDescriptor,
    HttpFtFileInfo,
};
use msg_rcs::imdn::{build_imdn_xml, parse_imdn_xml, ImdnDisposition, ImdnNotification};
use msg_rcs::mls_e2ee::MlsParticipant;
use msg_rcs::msrp::{
    build_ok_response, try_parse_msrp_message, MsrpMessage, MsrpReassembler,
};
use msg_rcs::sip::{
    build_sdp_msrp, parse_sdp_msrp, try_parse_sip_message, SdpMsrpSession, SipMessage, SipMethod,
    SipResponse, CAP_IARI_MLS_E2EE, CAP_IARI_RCSE_IM,
};
use msg_rcs::transport::{
    DirectImsConfig, DirectImsTransport, RcsCapabilityStatus, RcsTransport,
    SipDelegateBridgeTransport, TransportRouter,
};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;

#[tokio::test]
async fn full_gsma_up_27_30_loopback_e2e() {
    // ------------------------------------------------------------------------
    // 1. Mock ACS HTTP Server
    // ------------------------------------------------------------------------
    let acs_listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let acs_addr = acs_listener.local_addr().unwrap();

    // ------------------------------------------------------------------------
    // 2. Mock MSRP TCP Server
    // ------------------------------------------------------------------------
    let msrp_listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let msrp_addr = msrp_listener.local_addr().unwrap();
    let msrp_server_path = format!("msrp://{msrp_addr}/server-sess;tcp");
    let msrp_server_path_clone = msrp_server_path.clone();

    let msrp_task = tokio::spawn(async move {
        let (mut socket, _) = msrp_listener.accept().await.unwrap();
        let mut buf = Vec::new();
        let mut reassembler = MsrpReassembler::default();
        let mut chunk_count = 0usize;

        loop {
            if let Some((msg, consumed)) = try_parse_msrp_message(&buf).unwrap() {
                buf.drain(..consumed);
                if let MsrpMessage::Request(req) = msg {
                    chunk_count += 1;
                    let ok = build_ok_response(&req);
                    socket.write_all(&ok.to_bytes()).await.unwrap();
                    socket.flush().await.unwrap();
                    if let Some(done) = reassembler.push(&req).unwrap() {
                        return (done, chunk_count, msrp_server_path_clone);
                    }
                }
            } else {
                let mut tmp = [0u8; 4096];
                let n = socket.read(&mut tmp).await.unwrap();
                assert!(n > 0, "MSRP client closed before sending full message");
                buf.extend_from_slice(&tmp[..n]);
            }
        }
    });

    // ------------------------------------------------------------------------
    // 3. Mock SIP/IMS TCP Server (REGISTER 401->200, OPTIONS, INVITE+SDP+ACK)
    // ------------------------------------------------------------------------
    let sip_listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let sip_addr = sip_listener.local_addr().unwrap();

    let acs_xml = format!(
        r#"<?xml version="1.0"?>
<wap-provisioningdoc version="1.1">
  <characteristic type="VERS">
    <parm name="version" value="7"/>
    <parm name="validity" value="3600"/>
  </characteristic>
  <characteristic type="TOKEN">
    <parm name="token" value="loopback-token"/>
  </characteristic>
  <characteristic type="IMS">
    <parm name="Home_network_domain_name" value="ims.loopback.test"/>
    <parm name="Public_user_identity" value="sip:+14155550101@ims.loopback.test"/>
    <parm name="Private_user_identity" value="alice@ims.loopback.test"/>
    <characteristic type="P-CSCF_Address">
      <parm name="Address" value="{}"/>
      <parm name="Port" value="{}"/>
    </characteristic>
    <parm name="psSignalling" value="SIPoTCP"/>
  </characteristic>
  <characteristic type="SERVICES">
    <parm name="ChatAuth" value="1"/>
    <parm name="GroupChatAuth" value="1"/>
    <parm name="imCapAlwaysON" value="1"/>
    <parm name="MaxSizeStandalone" value="131072"/>
    <parm name="MaxSizeFileTr" value="51200"/>
    <parm name="ftHTTPCSURI" value="http://{acs_addr}/upload"/>
  </characteristic>
</wap-provisioningdoc>"#,
        sip_addr.ip(),
        sip_addr.port()
    );

    let acs_task = tokio::spawn(async move {
        let (mut sock, _) = acs_listener.accept().await.unwrap();
        let mut req_buf = vec![0u8; 4096];
        let n = sock.read(&mut req_buf).await.unwrap();
        let req_str = String::from_utf8_lossy(&req_buf[..n]);
        assert!(req_str.starts_with("GET /acs?"));
        assert!(req_str.contains("provisioning_version=5.1"));
        assert!(req_str.contains("rcs_version=7.0"));

        let resp = format!(
            "HTTP/1.1 200 OK\r\nContent-Type: application/vnd.wap.connectivity-xml\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{acs_xml}",
            acs_xml.len()
        );
        sock.write_all(resp.as_bytes()).await.unwrap();
        sock.flush().await.unwrap();
    });

    let sip_answer_path = msrp_server_path.clone();
    let sip_task = tokio::spawn(async move {
        let (mut sock, _) = sip_listener.accept().await.unwrap();
        let mut buf = Vec::new();
        let mut saw_register_unauth = false;
        let mut saw_register_auth = false;
        let mut saw_options = false;
        let mut saw_invite = false;
        let mut saw_ack = false;

        loop {
            if let Some((msg, consumed)) = try_parse_sip_message(&buf).unwrap() {
                buf.drain(..consumed);
                if let SipMessage::Request(req) = msg {
                    let via = req.get_header("Via").unwrap_or("").to_string();
                    let from = req.get_header("From").unwrap_or("").to_string();
                    let to = req.get_header("To").unwrap_or("").to_string();
                    let call_id = req.get_header("Call-ID").unwrap_or("").to_string();
                    let cseq = req.get_header("CSeq").unwrap_or("").to_string();

                    match req.method {
                        SipMethod::Register => {
                            let mut resp = if req.get_header("Authorization").is_none() {
                                saw_register_unauth = true;
                                let mut r = SipResponse::new(401, "Unauthorized");
                                r.header(
                                    "WWW-Authenticate",
                                    r#"Digest realm="ims.loopback.test", nonce="n0nc3-test", qop="auth", algorithm=SHA-256"#,
                                );
                                r
                            } else {
                                saw_register_auth = true;
                                let auth = req.get_header("Authorization").unwrap();
                                assert!(auth.contains("algorithm=SHA-256"));
                                assert!(auth.contains("username=\"alice@ims.loopback.test\""));
                                SipResponse::new(200, "OK")
                            };
                            resp.header("Via", via);
                            resp.header("From", from);
                            resp.header("To", format!("{to};tag=srv1"));
                            resp.header("Call-ID", call_id);
                            resp.header("CSeq", cseq);
                            sock.write_all(&resp.to_bytes()).await.unwrap();
                        }
                        SipMethod::Options => {
                            saw_options = true;
                            let mut resp = SipResponse::new(200, "OK");
                            resp.header("Via", via);
                            resp.header("From", from);
                            resp.header("To", format!("{to};tag=opt1"));
                            resp.header("Call-ID", call_id);
                            resp.header("CSeq", cseq);
                            resp.header(
                                "Contact",
                                format!("<sip:bob@ims.loopback.test>;{CAP_IARI_RCSE_IM};{CAP_IARI_MLS_E2EE}"),
                            );
                            sock.write_all(&resp.to_bytes()).await.unwrap();
                        }
                        SipMethod::Invite => {
                            saw_invite = true;
                            let offer = parse_sdp_msrp(std::str::from_utf8(&req.body).unwrap()).unwrap();
                            assert!(offer.accept_types.contains(&"message/cpim".to_string()));
                            let answer = SdpMsrpSession::new(
                                &msrp_addr.ip().to_string(),
                                msrp_addr.port(),
                                &sip_answer_path,
                                false,
                            );
                            let mut resp = SipResponse::new(200, "OK");
                            resp.header("Via", via);
                            resp.header("From", from);
                            resp.header("To", format!("{to};tag=inv1"));
                            resp.header("Call-ID", call_id);
                            resp.header("CSeq", cseq);
                            let resp = resp.with_body(
                                "application/sdp",
                                build_sdp_msrp(&answer).into_bytes(),
                            );
                            sock.write_all(&resp.to_bytes()).await.unwrap();
                        }
                        SipMethod::Ack => {
                            saw_ack = true;
                            break;
                        }
                        _ => {}
                    }
                    sock.flush().await.unwrap();
                }
            } else {
                let mut tmp = [0u8; 4096];
                let n = sock.read(&mut tmp).await.unwrap();
                if n == 0 {
                    break;
                }
                buf.extend_from_slice(&tmp[..n]);
            }
        }
        assert!(saw_register_unauth);
        assert!(saw_register_auth);
        assert!(saw_options);
        assert!(saw_invite);
        assert!(saw_ack);
    });

    // Execute ACS fetch & parse.
    let http = reqwest::Client::new();
    let acs_params = AcsRequestParams {
        endpoint_url: format!("http://{acs_addr}/acs"),
        msisdn: Some("+14155550101".into()),
        ..Default::default()
    };
    let cfg = fetch_acs_config(&acs_params, &http).await.unwrap();
    acs_task.await.unwrap();
    assert_eq!(cfg.ims_domain.as_deref(), Some("ims.loopback.test"));
    assert_eq!(cfg.sip_transport, AcsSipTransport::Tcp);
    assert_eq!(cfg.p_cscf_port, Some(sip_addr.port()));
    assert!(cfg.chat_auth);

    // Execute SIP REGISTER (401 Digest -> 200 OK).
    let ims = Arc::new(DirectImsTransport::new(
        DirectImsConfig {
            p_cscf_host: cfg.p_cscf_host.clone().unwrap(),
            p_cscf_port: cfg.p_cscf_port.unwrap(),
            use_tls: false,
            ims_domain: cfg.ims_domain.clone().unwrap(),
            impu: cfg.impu.clone().unwrap(),
            impi: cfg.impi.clone().unwrap(),
            password: "s3cr3t-password".into(),
            local_host: "127.0.0.1".into(),
            local_port: 5060,
            msrp_chunk_size: 48, // Force multi-chunk MSRP SEND!
            register_expires_secs: 3600,
        },
        None,
    ));
    let reg_resp = ims.register().await.unwrap();
    assert_eq!(reg_resp.status_code, 200);
    assert!(matches!(
        ims.status(),
        RcsCapabilityStatus::DirectImsRegistered { .. }
    ));

    // Execute SIP OPTIONS capability exchange.
    let opt_resp = ims.send_options("sip:+14155550102@ims.loopback.test").await.unwrap();
    assert_eq!(opt_resp.status_code, 200);
    assert!(opt_resp.get_header("Contact").unwrap().contains("rcse.im"));
    assert!(opt_resp.get_header("Contact").unwrap().contains("rcs.mls"));

    // Execute SIP INVITE with SDP MSRP offer/answer + chunked MSRP SEND carrying CPIM.
    let offer = SdpMsrpSession::new("127.0.0.1", 2855, "msrp://127.0.0.1:2855/alice;tcp", false);
    let (mut msrp_client, remote_sdp) = ims
        .invite_msrp_session("sip:+14155550102@ims.loopback.test", &offer)
        .await
        .unwrap();
    assert_eq!(remote_sdp.port, msrp_addr.port());
    sip_task.await.unwrap();

    let long_text = "Hello from Vela RCS UP 2.7/3.0 over chunked MSRP with RFC 3862 CPIM envelope framing!";
    let outbound_cpim = CpimMessage::plain_text(
        "sip:+14155550101@ims.loopback.test",
        "sip:+14155550102@ims.loopback.test",
        long_text,
    );
    let sent_id = msrp_client.send_cpim(&outbound_cpim).await.unwrap();
    let (reassembled, chunks_received, _srv_path) = msrp_task.await.unwrap();
    assert!(chunks_received > 1, "expected multi-chunk MSRP SEND");
    assert_eq!(reassembled.message_id, sent_id);
    let received_cpim = CpimMessage::parse(&reassembled.body).unwrap();
    assert_eq!(received_cpim.body_text().unwrap(), long_text);

    // ------------------------------------------------------------------------
    // 4. IMDN delivered & displayed XML round-trip
    // ------------------------------------------------------------------------
    let delivered = ImdnNotification::delivered(&sent_id).with_recipient("sip:+14155550102@ims");
    let delivered_parsed = parse_imdn_xml(&build_imdn_xml(&delivered)).unwrap();
    assert_eq!(delivered_parsed.disposition, ImdnDisposition::Delivered);
    assert_eq!(delivered_parsed.message_id, sent_id);

    let displayed = ImdnNotification::displayed(&sent_id);
    let displayed_parsed = parse_imdn_xml(&build_imdn_xml(&displayed)).unwrap();
    assert_eq!(displayed_parsed.disposition, ImdnDisposition::Displayed);

    // ------------------------------------------------------------------------
    // 5. isComposing active / idle XML round-trip
    // ------------------------------------------------------------------------
    let active = IsComposing::active(60);
    let active_parsed = parse_is_composing_xml(&build_is_composing_xml(&active)).unwrap();
    assert_eq!(active_parsed.state, ComposingState::Active);
    assert_eq!(active_parsed.refresh_secs, Some(60));

    let idle = IsComposing::idle();
    let idle_parsed = parse_is_composing_xml(&build_is_composing_xml(&idle)).unwrap();
    assert_eq!(idle_parsed.state, ComposingState::Idle);

    // ------------------------------------------------------------------------
    // 6. UP 2.7 reaction & edit CPIM round-trip
    // ------------------------------------------------------------------------
    let reaction = CpimMessage::reaction("sip:+1@ims", "sip:+2@ims", &sent_id, "❤️");
    let r_parsed = CpimMessage::parse(&reaction.to_bytes()).unwrap();
    assert_eq!(r_parsed.reference_type, Some(CpimReferenceType::Reaction));
    assert_eq!(r_parsed.reference_id.as_deref(), Some(sent_id.as_str()));
    assert_eq!(r_parsed.body_text().unwrap(), "❤️");

    let edit = CpimMessage::edit("sip:+1@ims", "sip:+2@ims", &sent_id, "Edited message body");
    let e_parsed = CpimMessage::parse(&edit.to_bytes()).unwrap();
    assert_eq!(e_parsed.reference_type, Some(CpimReferenceType::Edit));
    assert_eq!(e_parsed.body_text().unwrap(), "Edited message body");

    // ------------------------------------------------------------------------
    // 7. HTTP File Transfer XML round-trip + loopback upload/download
    // ------------------------------------------------------------------------
    let ft_listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let ft_addr = ft_listener.local_addr().unwrap();
    let expected_desc = HttpFtDescriptor {
        thumbnail: Some(HttpFtFileInfo {
            file_size: 128,
            file_name: Some("thumb.png".into()),
            content_type: "image/png".into(),
            url: format!("http://{ft_addr}/dl/thumb"),
            until: Some("2027-01-01T00:00:00Z".into()),
            playing_length: None,
        }),
        file_info: HttpFtFileInfo {
            file_size: 11,
            file_name: Some("hello.txt".into()),
            content_type: "text/plain".into(),
            url: format!("http://{ft_addr}/dl/hello.txt"),
            until: Some("2027-01-01T00:00:00Z".into()),
            playing_length: None,
        },
    };
    let ft_xml = build_http_ft_xml(&expected_desc);
    assert_eq!(parse_http_ft_xml(&ft_xml).unwrap(), expected_desc);

    let ft_xml_clone = ft_xml.clone();
    let ft_task = tokio::spawn(async move {
        // First request: POST /upload
        let (mut s1, _) = ft_listener.accept().await.unwrap();
        let mut buf = vec![0u8; 4096];
        let _ = s1.read(&mut buf).await.unwrap();
        let resp1 = format!(
            "HTTP/1.1 200 OK\r\nContent-Type: application/vnd.gsma.rcs-ft-http+xml\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{ft_xml_clone}",
            ft_xml_clone.len()
        );
        s1.write_all(resp1.as_bytes()).await.unwrap();
        s1.flush().await.unwrap();

        // Second request: GET /dl/hello.txt
        let (mut s2, _) = ft_listener.accept().await.unwrap();
        let mut buf2 = vec![0u8; 2048];
        let _ = s2.read(&mut buf2).await.unwrap();
        let payload = b"hello world";
        let resp2 = format!(
            "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
            payload.len()
        );
        s2.write_all(resp2.as_bytes()).await.unwrap();
        s2.write_all(payload).await.unwrap();
        s2.flush().await.unwrap();
    });

    let uploaded = upload_file_http(
        &http,
        &format!("http://{ft_addr}/upload"),
        "hello.txt",
        "text/plain",
        b"hello world".to_vec(),
        Some(("u", "p")),
    )
    .await
    .unwrap();
    assert_eq!(uploaded, expected_desc);
    let (dl_bytes, dl_ct) = download_file_http(&http, &uploaded.file_info.url, Some(("u", "p")))
        .await
        .unwrap();
    ft_task.await.unwrap();
    assert_eq!(dl_bytes, b"hello world");
    assert_eq!(dl_ct.as_deref(), Some("text/plain"));

    // ------------------------------------------------------------------------
    // 8. UP 3.0 MLS E2EE group create -> Welcome -> encrypt/decrypt -> remove blocks member
    // ------------------------------------------------------------------------
    let alice = MlsParticipant::generate("sip:+14155550101@ims.loopback.test").unwrap();
    let bob = MlsParticipant::generate("sip:+14155550102@ims.loopback.test").unwrap();
    let mallory = MlsParticipant::generate("sip:+14155550199@ims.loopback.test").unwrap();

    let mut alice_group = alice.create_group(Some(b"rcs-mls-group-e2e".to_vec())).unwrap();
    let add_bob = alice_group.add_member(&bob.generate_key_package().unwrap()).unwrap();
    let mut bob_group = bob.join_from_welcome(&add_bob.welcome_bytes[0]).unwrap();

    let add_mallory = alice_group
        .add_member(&mallory.generate_key_package().unwrap())
        .unwrap();
    bob_group.process_commit(&add_mallory.commit_bytes).unwrap();
    let mut mallory_group = mallory
        .join_from_welcome(&add_mallory.welcome_bytes[0])
        .unwrap();

    // All 3 can decrypt in epoch 2.
    let msg_ep2 = alice_group
        .encrypt_cpim(&CpimMessage::plain_text(
            alice.identity(),
            "group@ims.loopback.test",
            "epoch 2 message",
        ))
        .unwrap();
    assert_eq!(
        bob_group.decrypt_cpim(&msg_ep2).unwrap().0.body_text().unwrap(),
        "epoch 2 message"
    );
    assert_eq!(
        mallory_group.decrypt_cpim(&msg_ep2).unwrap().0.body_text().unwrap(),
        "epoch 2 message"
    );

    // Remove Mallory -> epoch ratchet rotates keys -> Mallory cannot decrypt epoch 3!
    let rem = alice_group.remove_member(mallory.identity()).unwrap();
    bob_group.process_commit(&rem.commit_bytes).unwrap();

    let msg_ep3 = alice_group
        .encrypt_cpim(&CpimMessage::plain_text(
            alice.identity(),
            "group@ims.loopback.test",
            "epoch 3 confidential",
        ))
        .unwrap();
    let (dec3, sender3) = bob_group.decrypt_cpim(&msg_ep3).unwrap();
    assert_eq!(sender3, alice.identity());
    assert_eq!(dec3.body_text().unwrap(), "epoch 3 confidential");
    assert!(mallory_group.decrypt_cpim(&msg_ep3).is_err());

    // ------------------------------------------------------------------------
    // 9. SipDelegateBridgeTransport outbound/inbound callback round-trip & Router fallback
    // ------------------------------------------------------------------------
    let captured_outbound = Arc::new(Mutex::new(Vec::<String>::new()));
    let captured_clone = captured_outbound.clone();
    let bridge = Arc::new(SipDelegateBridgeTransport::new(
        "sip:+14155550101@ims.loopback.test",
        "ims.loopback.test",
    ));
    bridge.set_outbound_callback(Arc::new(move |raw_sip| {
        captured_clone.lock().unwrap().push(raw_sip);
        Ok(())
    }));

    let router = TransportRouter::new().with_sip_delegate(bridge.clone());
    assert_eq!(
        router.overall_status(),
        RcsCapabilityStatus::AndroidSipDelegateActive
    );
    assert_eq!(
        router.select_transport("+14155550102", true),
        MessageTransport::RcsIms
    );
    assert_eq!(
        router.select_transport("+14155550103", false),
        MessageTransport::Sms
    );

    let receipt = bridge
        .send_cpim("sip:+14155550102@ims.loopback.test", &outbound_cpim)
        .await
        .unwrap();
    assert_eq!(receipt.transport, MessageTransport::RcsIms);
    let sent_sip = captured_outbound.lock().unwrap().pop().unwrap();
    assert!(sent_sip.starts_with("MESSAGE sip:+14155550102@ims.loopback.test SIP/2.0\r\n"));

    // Feed inbound raw SIP back through the bridge.
    bridge.on_sip_message_received(&sent_sip).unwrap();
    let SipMessage::Request(inbound_req) = bridge.recv_sip_message().await.unwrap() else {
        panic!("expected SIP MESSAGE request");
    };
    assert_eq!(inbound_req.method, SipMethod::Message);
    let inbound_cpim = CpimMessage::parse(&inbound_req.body).unwrap();
    assert_eq!(inbound_cpim.body_text().unwrap(), long_text);

    // When unavailable, router honestly reports unavailability and falls back to SMS.
    bridge.set_unavailable("carrier disabled SipDelegate");
    assert_eq!(
        router.select_transport("+14155550102", true),
        MessageTransport::Sms
    );
    assert!(matches!(
        router.overall_status(),
        RcsCapabilityStatus::AndroidSipDelegateUnavailable { .. }
    ));
}
