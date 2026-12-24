-- An opt-out is recorded at once, even while another write for the shipment is being sent.
DROP INDEX one_unsettled_decision;
CREATE UNIQUE INDEX one_unsettled_decision ON decisions (key_hash, awb)
    WHERE status IN ('PENDING', 'UNKNOWN') AND kind <> 'OPT_OUT';
