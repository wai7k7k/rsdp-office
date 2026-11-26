package com.rsdp.officeproduct.importer.office.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class MeetingWizardSpaceSupportTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test void calculatesAreaBandAndGeometryFingerprint() {
        ObjectNode zone = zone();
        assertEquals(0, BigDecimal.valueOf(12.000).compareTo(MeetingWizardSpaceSupport.areaSquareMeters(zone)));
        assertEquals("SMALL", MeetingWizardSpaceSupport.areaBand(MeetingWizardSpaceSupport.areaSquareMeters(zone)));
        String original = MeetingWizardSpaceSupport.fingerprint(json, zone);
        zone.put("name", "改名不影响布局指纹");
        assertEquals(original, MeetingWizardSpaceSupport.fingerprint(json, zone));
        zone.put("actualWidthMm", 4001);
        assertNotEquals(original, MeetingWizardSpaceSupport.fingerprint(json, zone));
    }

    @Test void areaBoundaryUsesLargerBand() {
        assertEquals("SMALL", MeetingWizardSpaceSupport.areaBand(BigDecimal.TEN));
        assertEquals("MEDIUM", MeetingWizardSpaceSupport.areaBand(BigDecimal.valueOf(20)));
        assertEquals("LARGE", MeetingWizardSpaceSupport.areaBand(BigDecimal.valueOf(45)));
    }

    private ObjectNode zone() {
        ObjectNode zone = json.createObjectNode();
        zone.put("id", "ZONE-1");
        zone.put("kind", "zone");
        zone.put("reviewUnit", "mm");
        zone.put("actualWidthMm", 3000);
        zone.put("actualDepthMm", 4000);
        var polygon = zone.putArray("polygon");
        polygon.addArray().add(0).add(0);
        polygon.addArray().add(3000).add(0);
        polygon.addArray().add(3000).add(4000);
        polygon.addArray().add(0).add(4000);
        return zone;
    }
}


