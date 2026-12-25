package ai.flow.common.nap;

/** GENERADO por control-app/referencia/gen_dbc_java.py desde la DBC tesla_preap de NAP. No editar a mano. */
public final class NapDbc {
    private NapDbc() {}
    public static final NapCan.Msg ESP_B = new NapCan.Msg("ESP_B", 0x155, 8, new NapCan.Sig[]{new NapCan.Sig("ESP_BChecksum", 32, 39, 8, false, 1.0, 0.0, false), new NapCan.Sig("ESP_BCounter", 59, 62, 4, false, 1.0, 0.0, false), new NapCan.Sig("ESP_vehicleSpeed", 48, 47, 16, false, 0.00999999978, 0.0, false), new NapCan.Sig("ESP_vehicleSpeedQF", 56, 57, 2, false, 1.0, 0.0, false), new NapCan.Sig("ESP_wheelPulseCountFrL", 0, 7, 8, false, 1.0, 0.0, false), new NapCan.Sig("ESP_wheelPulseCountFrR", 8, 15, 8, false, 1.0, 0.0, false), new NapCan.Sig("ESP_wheelPulseCountReL", 16, 23, 8, false, 1.0, 0.0, false), new NapCan.Sig("ESP_wheelPulseCountReR", 24, 31, 8, false, 1.0, 0.0, false)});
    public static final NapCan.Msg BrakeMessage = new NapCan.Msg("BrakeMessage", 0x20a, 8, new NapCan.Sig[]{new NapCan.Sig("driverBrakeStatus", 2, 3, 2, false, 1.0, 0.0, true),
        // El giro del coche (ESP_C ESP_yawRate del DBC de Model S, 32|12 Intel, ×0,001 −2 rad/s, izquierda +). Frente al
        // rumbo GPS en 4 viajes: r 0,999, escala 0,99, cero fijo +0,0040 rad/s.
        new NapCan.Sig("ESP_yawRate", 32, 43, 12, false, 0.001, -2.0, true)});
    public static final NapCan.Msg DI_state = new NapCan.Msg("DI_state", 0x368, 8, new NapCan.Sig[]{new NapCan.Sig("DI_systemState", 0, 2, 3, false, 1.0, 0.0, true), new NapCan.Sig("DI_vehicleHoldState", 3, 5, 3, false, 1.0, 0.0, true), new NapCan.Sig("DI_proximity", 6, 6, 1, false, 1.0, 0.0, true), new NapCan.Sig("DI_driveReady", 7, 7, 1, false, 1.0, 0.0, true), new NapCan.Sig("DI_regenLight", 8, 8, 1, false, 1.0, 0.0, true), new NapCan.Sig("DI_state", 9, 11, 3, false, 1.0, 0.0, true), new NapCan.Sig("DI_cruiseState", 12, 15, 4, false, 1.0, 0.0, true), new NapCan.Sig("DI_analogSpeed", 16, 27, 12, false, 0.1, 0.0, true), new NapCan.Sig("DI_immobilizerState", 28, 30, 3, false, 1.0, 0.0, true), new NapCan.Sig("DI_speedUnits", 31, 31, 1, false, 1.0, 0.0, true), new NapCan.Sig("DI_cruiseSet", 32, 40, 9, false, 0.5, 0.0, true), new NapCan.Sig("DI_aebState", 41, 43, 3, false, 1.0, 0.0, true), new NapCan.Sig("DI_stateCounter", 44, 47, 4, false, 1.0, 0.0, true), new NapCan.Sig("DI_digitalSpeed", 48, 55, 8, false, 1.0, 0.0, true), new NapCan.Sig("DI_stateChecksum", 56, 63, 8, false, 1.0, 0.0, true)});
    public static final NapCan.Msg DI_torque2 = new NapCan.Msg("DI_torque2", 0x118, 6, new NapCan.Sig[]{new NapCan.Sig("DI_torqueEstimate", 0, 11, 12, true, 0.5, 0.0, true), new NapCan.Sig("DI_gear", 12, 14, 3, false, 1.0, 0.0, true), new NapCan.Sig("DI_brakePedal", 15, 15, 1, false, 1.0, 0.0, true), new NapCan.Sig("DI_vehicleSpeed", 16, 27, 12, false, 0.05, -25.0, true), new NapCan.Sig("DI_gearRequest", 28, 30, 3, false, 1.0, 0.0, true), new NapCan.Sig("DI_torqueInterfaceFailure", 31, 31, 1, false, 1.0, 0.0, true), new NapCan.Sig("DI_torque2Counter", 32, 35, 4, false, 1.0, 0.0, true), new NapCan.Sig("DI_brakePedalState", 36, 37, 2, false, 1.0, 0.0, true), new NapCan.Sig("DI_epbParkRequest", 38, 38, 1, false, 1.0, 0.0, true), new NapCan.Sig("DI_epbInterfaceReady", 39, 39, 1, false, 1.0, 0.0, true), new NapCan.Sig("DI_torque2Checksum", 40, 47, 8, false, 1.0, 0.0, true)});
    public static final NapCan.Msg GTW_carState = new NapCan.Msg("GTW_carState", 0x318, 8, new NapCan.Sig[]{new NapCan.Sig("YEAR", 0, 6, 7, false, 1.0, 2000.0, true), new NapCan.Sig("CERRD", 7, 7, 1, false, 1.0, 0.0, true), new NapCan.Sig("MONTH", 8, 11, 4, false, 1.0, 0.0, true), new NapCan.Sig("DOOR_STATE_FL", 12, 13, 2, false, 1.0, 0.0, true), new NapCan.Sig("DOOR_STATE_FR", 14, 15, 2, false, 1.0, 0.0, true), new NapCan.Sig("SECOND", 16, 21, 6, false, 1.0, 0.0, true), new NapCan.Sig("DOOR_STATE_RL", 22, 23, 2, false, 1.0, 0.0, true), new NapCan.Sig("Hour", 24, 28, 5, false, 1.0, 0.0, true), new NapCan.Sig("DOOR_STATE_RR", 29, 30, 2, false, 1.0, 0.0, true), new NapCan.Sig("DAY", 32, 36, 5, false, 1.0, 0.0, true), new NapCan.Sig("MINUTE", 40, 45, 6, false, 1.0, 0.0, true), new NapCan.Sig("BOOT_STATE", 46, 47, 2, false, 1.0, 0.0, true), new NapCan.Sig("GTW_updateInProgress", 48, 49, 2, false, 1.0, 0.0, true), new NapCan.Sig("DOOR_STATE_FrontTrunk", 50, 51, 2, false, 1.0, 0.0, true), new NapCan.Sig("MCU_factoryMode", 52, 52, 1, false, 1.0, 0.0, true), new NapCan.Sig("MCU_transportModeOn", 53, 53, 1, false, 1.0, 0.0, false), new NapCan.Sig("BC_headLightLStatus", 54, 55, 2, false, 1.0, 0.0, false), new NapCan.Sig("BC_headLightRStatus", 56, 57, 2, false, 1.0, 0.0, false), new NapCan.Sig("BC_indicatorLStatus", 58, 59, 2, false, 1.0, 0.0, false), new NapCan.Sig("BC_indicatorRStatus", 60, 61, 2, false, 1.0, 0.0, false)});
    public static final NapCan.Msg STW_ANGLHP_STAT = new NapCan.Msg("STW_ANGLHP_STAT", 0xe, 8, new NapCan.Sig[]{new NapCan.Sig("StW_AnglHP", 8, 5, 14, false, 0.1, -819.2, false), new NapCan.Sig("StW_AnglHP_Spd", 24, 21, 14, false, 0.5, -4096.0, false), new NapCan.Sig("StW_AnglHP_Sens_Stat", 32, 33, 2, false, 1.0, 0.0, false), new NapCan.Sig("StW_AnglHP_Sens_Id", 34, 35, 2, false, 1.0, 0.0, false), new NapCan.Sig("MC_STW_ANGLHP_STAT", 52, 55, 4, false, 1.0, 0.0, false), new NapCan.Sig("CRC_STW_ANGLHP_STAT", 56, 63, 8, false, 1.0, 0.0, false)});
    public static final NapCan.Msg EPAS_sysStatus = new NapCan.Msg("EPAS_sysStatus", 0x370, 8, new NapCan.Sig[]{new NapCan.Sig("EPAS_currentTuneMode", 4, 7, 4, false, 1.0, 0.0, false), new NapCan.Sig("EPAS_eacErrorCode", 20, 23, 4, false, 1.0, 0.0, false), new NapCan.Sig("EPAS_eacStatus", 53, 55, 3, false, 1.0, 0.0, false), new NapCan.Sig("EPAS_handsOnLevel", 38, 39, 2, false, 1.0, 0.0, false), new NapCan.Sig("EPAS_internalSAS", 40, 37, 14, false, 0.1, -819.200012, false), new NapCan.Sig("EPAS_steeringFault", 2, 2, 1, false, 1.0, 0.0, false), new NapCan.Sig("EPAS_steeringRackForce", 8, 1, 10, false, 50.0, -25575.0, false), new NapCan.Sig("EPAS_steeringReduced", 3, 3, 1, false, 1.0, 0.0, false), new NapCan.Sig("EPAS_sysStatusChecksum", 56, 63, 8, false, 1.0, 0.0, false), new NapCan.Sig("EPAS_sysStatusCounter", 48, 51, 4, false, 1.0, 0.0, false), new NapCan.Sig("EPAS_torsionBarTorque", 24, 19, 12, false, 0.01, -20.5, false)});
    public static final NapCan.Msg STW_ACTN_RQ = new NapCan.Msg("STW_ACTN_RQ", 0x45, 8, new NapCan.Sig[]{new NapCan.Sig("SpdCtrlLvr_Stat", 0, 5, 6, false, 1.0, 0.0, true), new NapCan.Sig("VSL_Enbl_Rq", 6, 6, 1, false, 1.0, 0.0, true), new NapCan.Sig("SpdCtrlLvrStat_Inv", 7, 7, 1, false, 1.0, 0.0, true), new NapCan.Sig("DTR_Dist_Rq", 8, 15, 8, false, 1.0, 0.0, true), new NapCan.Sig("TurnIndLvr_Stat", 16, 17, 2, false, 1.0, 0.0, true), new NapCan.Sig("HiBmLvr_Stat", 18, 19, 2, false, 1.0, 0.0, true), new NapCan.Sig("WprWashSw_Psd", 20, 21, 2, false, 1.0, 0.0, true), new NapCan.Sig("WprWash_R_Sw_Posn_V2", 22, 23, 2, false, 1.0, 0.0, true), new NapCan.Sig("StW_Lvr_Stat", 24, 26, 3, false, 1.0, 0.0, true), new NapCan.Sig("StW_Cond_Flt", 27, 27, 1, false, 1.0, 0.0, true), new NapCan.Sig("StW_Cond_Psd", 28, 29, 2, false, 1.0, 0.0, true), new NapCan.Sig("HrnSw_Psd", 30, 31, 2, false, 1.0, 0.0, true), new NapCan.Sig("StW_Sw00_Psd", 32, 32, 1, false, 1.0, 0.0, true), new NapCan.Sig("StW_Sw01_Psd", 33, 33, 1, false, 1.0, 0.0, true), new NapCan.Sig("StW_Sw02_Psd", 34, 34, 1, false, 1.0, 0.0, true), new NapCan.Sig("StW_Sw03_Psd", 35, 35, 1, false, 1.0, 0.0, true), new NapCan.Sig("StW_Sw04_Psd", 36, 36, 1, false, 1.0, 0.0, true), new NapCan.Sig("StW_Sw05_Psd", 37, 37, 1, false, 1.0, 0.0, true), new NapCan.Sig("StW_Sw06_Psd", 38, 38, 1, false, 1.0, 0.0, true), new NapCan.Sig("StW_Sw07_Psd", 39, 39, 1, false, 1.0, 0.0, true), new NapCan.Sig("StW_Sw08_Psd", 40, 40, 1, false, 1.0, 0.0, true), new NapCan.Sig("StW_Sw09_Psd", 41, 41, 1, false, 1.0, 0.0, true), new NapCan.Sig("StW_Sw10_Psd", 42, 42, 1, false, 1.0, 0.0, true), new NapCan.Sig("StW_Sw11_Psd", 43, 43, 1, false, 1.0, 0.0, true), new NapCan.Sig("StW_Sw12_Psd", 44, 44, 1, false, 1.0, 0.0, true), new NapCan.Sig("StW_Sw13_Psd", 45, 45, 1, false, 1.0, 0.0, true), new NapCan.Sig("StW_Sw14_Psd", 46, 46, 1, false, 1.0, 0.0, true), new NapCan.Sig("StW_Sw15_Psd", 47, 47, 1, false, 1.0, 0.0, true), new NapCan.Sig("WprSw6Posn", 48, 50, 3, false, 1.0, 0.0, true), new NapCan.Sig("MC_STW_ACTN_RQ", 52, 55, 4, false, 1.0, 0.0, true), new NapCan.Sig("CRC_STW_ACTN_RQ", 56, 63, 8, false, 1.0, 0.0, true)});
    public static final NapCan.Msg DI_torque1 = new NapCan.Msg("DI_torque1", 0x108, 8, new NapCan.Sig[]{new NapCan.Sig("DI_torqueDriver", 0, 12, 13, true, 0.25, 0.0, true), new NapCan.Sig("DI_torque1Counter", 13, 15, 3, false, 1.0, 0.0, true), new NapCan.Sig("DI_torqueMotor", 16, 28, 13, true, 0.25, 0.0, true), new NapCan.Sig("DI_soptState", 29, 31, 3, false, 1.0, 0.0, true), new NapCan.Sig("DI_motorRPM", 32, 47, 16, true, 1.0, 0.0, true), new NapCan.Sig("DI_pedalPos", 48, 55, 8, false, 0.4, 0.0, true), new NapCan.Sig("DI_torque1Checksum", 56, 63, 8, false, 1.0, 0.0, true)});
    public static final NapCan.Msg GAS_SENSOR = new NapCan.Msg("GAS_SENSOR", 0x552, 6, new NapCan.Sig[]{new NapCan.Sig("INTERCEPTOR_GAS", 8, 7, 16, false, 0.0507968128, -22.85856576, false), new NapCan.Sig("INTERCEPTOR_GAS2", 24, 23, 16, false, 0.1015936256, -22.85856576, false), new NapCan.Sig("STATE", 32, 35, 4, false, 1.0, 0.0, false), new NapCan.Sig("IDX", 36, 39, 4, false, 1.0, 0.0, false), new NapCan.Sig("CHECKSUM", 40, 47, 8, false, 1.0, 0.0, false)});
    public static final NapCan.Msg DAS_steeringControl = new NapCan.Msg("DAS_steeringControl", 0x488, 4, new NapCan.Sig[]{new NapCan.Sig("DAS_steeringControlType", 22, 23, 2, false, 1.0, 0.0, false), new NapCan.Sig("DAS_steeringControlChecksum", 24, 31, 8, false, 1.0, 0.0, false), new NapCan.Sig("DAS_steeringControlCounter", 16, 19, 4, false, 1.0, 0.0, false), new NapCan.Sig("DAS_steeringAngleRequest", 8, 6, 15, false, 0.1, -1638.35, false), new NapCan.Sig("DAS_steeringHapticRequest", 7, 7, 1, false, 1.0, 0.0, false)});
    public static final NapCan.Msg EPB_epasControl = new NapCan.Msg("EPB_epasControl", 0x214, 3, new NapCan.Sig[]{new NapCan.Sig("EPB_epasControlChecksum", 16, 23, 8, false, 1.0, 0.0, false), new NapCan.Sig("EPB_epasControlCounter", 8, 11, 4, false, 1.0, 0.0, false), new NapCan.Sig("EPB_epasEACAllow", 0, 2, 3, false, 1.0, 0.0, false)});
    public static final NapCan.Msg[] ALL = {ESP_B, BrakeMessage, DI_state, DI_torque2, GTW_carState, STW_ANGLHP_STAT, EPAS_sysStatus, STW_ACTN_RQ, DI_torque1, GAS_SENSOR, DAS_steeringControl, EPB_epasControl};
    /** EPAS_sysStatus.EPAS_eacStatus */
    public static final int EPAS_eacStatus_EAC_INHIBITED = 0;
    public static final int EPAS_eacStatus_EAC_AVAILABLE = 1;
    public static final int EPAS_eacStatus_EAC_ACTIVE = 2;
    public static final int EPAS_eacStatus_EAC_FAULT = 3;
    public static final int EPAS_eacStatus_SNA = 4;
    /** EPAS_sysStatus.EPAS_eacErrorCode */
    public static final int EPAS_eacErrorCode_EAC_ERROR_IDLE = 0;
    public static final int EPAS_eacErrorCode_EAC_ERROR_MIN_SPEED = 1;
    public static final int EPAS_eacErrorCode_EAC_ERROR_MAX_SPEED = 2;
    public static final int EPAS_eacErrorCode_EAC_ERROR_HANDS_ON = 3;
    public static final int EPAS_eacErrorCode_EAC_ERROR_TMP_FAULT = 4;
    public static final int EPAS_eacErrorCode_EAR_ERROR_MAX_STEER_DELTA = 5;
    public static final int EPAS_eacErrorCode_EAC_ERROR_HIGH_ANGLE_REQ = 6;
    public static final int EPAS_eacErrorCode_EAC_ERROR_HIGH_ANGLE_RATE_REQ = 7;
    public static final int EPAS_eacErrorCode_EAC_ERROR_HIGH_ANGLE_SAFETY = 8;
    public static final int EPAS_eacErrorCode_EAC_ERROR_HIGH_ANGLE_RATE_SAFETY = 9;
    public static final int EPAS_eacErrorCode_EAC_ERROR_HIGH_MMOT_SAFETY = 10;
    public static final int EPAS_eacErrorCode_EAC_ERROR_HIGH_TORSION_SAFETY = 11;
    public static final int EPAS_eacErrorCode_EAC_ERROR_LOW_ASSIST = 12;
    public static final int EPAS_eacErrorCode_EAC_ERROR_PINION_VEL_DIFF = 13;
    public static final int EPAS_eacErrorCode_EAC_ERROR_EPB_INHIBIT = 14;
    public static final int EPAS_eacErrorCode_SNA = 15;
    /** DI_state.DI_cruiseState */
    public static final int DI_cruiseState_OFF = 0;
    public static final int DI_cruiseState_STANDBY = 1;
    public static final int DI_cruiseState_ENABLED = 2;
    public static final int DI_cruiseState_STANDSTILL = 3;
    public static final int DI_cruiseState_OVERRIDE = 4;
    public static final int DI_cruiseState_FAULT = 5;
    public static final int DI_cruiseState_PRE_FAULT = 6;
    public static final int DI_cruiseState_PRE_CANCEL = 7;
    /** DI_state.DI_speedUnits */
    public static final int DI_speedUnits_MPH = 0;
    public static final int DI_speedUnits_KPH = 1;
    /** DI_torque2.DI_gear */
    public static final int DI_gear_DI_GEAR_INVALID = 0;
    public static final int DI_gear_DI_GEAR_P = 1;
    public static final int DI_gear_DI_GEAR_R = 2;
    public static final int DI_gear_DI_GEAR_N = 3;
    public static final int DI_gear_DI_GEAR_D = 4;
    public static final int DI_gear_DI_GEAR_SNA = 7;
    /** GTW_carState.DOOR_STATE_FL */
    public static final int DOOR_STATE_FL_CLOSED = 0;
    public static final int DOOR_STATE_FL_OPEN = 1;
    public static final int DOOR_STATE_FL_INIT = 2;
    public static final int DOOR_STATE_FL_SNA = 3;
    /** GTW_carState.DOOR_STATE_FR */
    public static final int DOOR_STATE_FR_CLOSED = 0;
    public static final int DOOR_STATE_FR_OPEN = 1;
    public static final int DOOR_STATE_FR_INIT = 2;
    public static final int DOOR_STATE_FR_SNA = 3;
    /** GTW_carState.DOOR_STATE_RL */
    public static final int DOOR_STATE_RL_CLOSED = 0;
    public static final int DOOR_STATE_RL_OPEN = 1;
    public static final int DOOR_STATE_RL_INIT = 2;
    public static final int DOOR_STATE_RL_SNA = 3;
    /** GTW_carState.DOOR_STATE_RR */
    public static final int DOOR_STATE_RR_CLOSED = 0;
    public static final int DOOR_STATE_RR_OPEN = 1;
    public static final int DOOR_STATE_RR_INIT = 2;
    public static final int DOOR_STATE_RR_SNA = 3;
    /** GTW_carState.DOOR_STATE_FrontTrunk */
    public static final int DOOR_STATE_FrontTrunk_CLOSED = 0;
    public static final int DOOR_STATE_FrontTrunk_OPEN = 1;
    public static final int DOOR_STATE_FrontTrunk_INIT = 2;
    public static final int DOOR_STATE_FrontTrunk_SNA = 3;
    /** GTW_carState.BOOT_STATE */
    public static final int BOOT_STATE_CLOSED = 0;
    public static final int BOOT_STATE_OPEN = 1;
    public static final int BOOT_STATE_INIT = 2;
    public static final int BOOT_STATE_SNA = 3;
}
